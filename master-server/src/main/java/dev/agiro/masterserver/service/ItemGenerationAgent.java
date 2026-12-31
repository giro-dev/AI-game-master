package dev.agiro.masterserver.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.agiro.masterserver.dto.CharacterBlueprintDto;
import dev.agiro.masterserver.dto.CreateCharacterRequest;
import dev.agiro.masterserver.dto.CreateCharacterResponse;
import dev.agiro.masterserver.dto.ItemCatalogDto;
import dev.agiro.masterserver.dto.ReferenceCharacterDto;
import dev.agiro.masterserver.dto.SystemProfileDto;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Service;
import dev.agiro.masterserver.util.ParallelCalls;

import java.util.*;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Specialized agent for generating items for a character based on its
 * concept, system profile and RAG item context.
 */
@Slf4j
@Service
public class ItemGenerationAgent {

    private final ChatClient chatClient;
    private final ObjectMapper objectMapper;
    private final SystemProfileService systemProfileService;
    private final SystemAwarePromptBuilder promptBuilder;
    private final RAGService ragService;
    private final ItemSelectionAgent itemSelectionAgent;

    private static final String FALLBACK_ITEMS_PROMPT = """
            You are an expert at creating items for tabletop RPG characters.
            Based on the character concept and available item types, create 2-4 relevant items.
            Respond ONLY with valid JSON array.
            Language: {language}
            """;

    public ItemGenerationAgent(ChatClient.Builder chatClientBuilder,
                               ObjectMapper objectMapper,
                               SystemProfileService systemProfileService,
                               SystemAwarePromptBuilder promptBuilder,
                               RAGService ragService,
                               ItemSelectionAgent itemSelectionAgent,
                               ModelRoutingService modelRoutingService) {
        this.chatClient = chatClientBuilder
                .defaultOptions(modelRoutingService.optionsFor("item-generator"))
                .build();
        this.objectMapper = objectMapper;
        this.systemProfileService = systemProfileService;
        this.promptBuilder = promptBuilder;
        this.ragService = ragService;
        this.itemSelectionAgent = itemSelectionAgent;
    }

    /**
     * Items of the types that the compendia offer are chosen from there; only the rest are written from scratch.
     */
    public List<CreateCharacterResponse.ItemDto> generateItems(
            Map<String, Object> coreConcept,
            Map<String, Object> systemData,
            CreateCharacterRequest request,
            String language) throws Exception {

        ItemCatalogDto catalog = request.getItemCatalog();
        if (catalog == null || catalog.lists() == null || catalog.lists().isEmpty()) {
            return writeItems(coreConcept, request, language, Set.of());
        }
        Set<String> offered = catalog.lists().stream().map(ItemCatalogDto.ItemList::type).collect(Collectors.toSet());
        Future<List<CreateCharacterResponse.ItemDto>> chosen = ParallelCalls.submit(() -> ParallelCalls.withRetry(
                () -> itemSelectionAgent.select(coreConcept, systemData, request, language)));
        List<CreateCharacterResponse.ItemDto> written = writeItems(coreConcept, request, language, offered);

        List<CreateCharacterResponse.ItemDto> items = new ArrayList<>(ParallelCalls.await(chosen));
        log.info("Chose {} items from the compendia", items.size());
        written.stream().filter(item -> !offered.contains(item.getType())).forEach(items::add);
        return items;
    }

    /** @param offered item types that are already covered */
    private List<CreateCharacterResponse.ItemDto> writeItems(
            Map<String, Object> coreConcept,
            CreateCharacterRequest request,
            String language,
            Set<String> offered) throws Exception {

        String systemId = request.getBlueprint().getSystemId();
        var refOpt = request.getReferenceCharacter() != null
                ? java.util.Optional.of(request.getReferenceCharacter())
                : systemProfileService.getReferenceCharacter(systemId, request.getActorType());

        boolean hasBlueprint = request.getBlueprint().getAvailableItems() != null &&
                !request.getBlueprint().getAvailableItems().isEmpty();
        boolean hasReference = refOpt.isPresent() && refOpt.get().getItems() != null &&
                !refOpt.get().getItems().isEmpty();

        if (!hasBlueprint && !hasReference) {
            log.info("No available items in blueprint and no reference character, skipping item generation");
            return List.of();
        }

        SystemProfileDto profile = resolveProfile(systemId);

        // Detect required (character-definition) item types from the reference character.
        // In systems like Hitos every character MUST have skills (habilidad), traits (rasgo),
        // etc. as embedded items — they are NOT optional equipment.
        List<String> requiredItemTypes = extractRequiredItemTypes(refOpt).stream().filter(type -> !offered.contains(type)).toList();
        log.info("Required CDI types from reference '{}': {}",
                refOpt.map(ReferenceCharacterDto::getLabel).orElse("none"), requiredItemTypes);

        // Equipment = blueprint item types NOT already covered by CDI types
        List<CharacterBlueprintDto.ItemTypeDto> equipmentTypes = filterEquipmentTypes(
                request.getBlueprint().getAvailableItems(),
                Stream.concat(requiredItemTypes.stream(), offered.stream()).toList());

        // RAG context scoped to equipment types only (CDIs come from the reference)
        String itemContext = buildRagContext(equipmentTypes, systemId);

        List<CreateCharacterResponse.ItemDto> allItems = new ArrayList<>();

        // Launch Pass A and Pass B in parallel when both are needed
        boolean runPassA = hasReference && !requiredItemTypes.isEmpty();
        boolean runPassB = !equipmentTypes.isEmpty();

        Future<List<CreateCharacterResponse.ItemDto>> passAFuture = null;
        Future<List<CreateCharacterResponse.ItemDto>> passBFuture = null;

        if (runPassA) {
            final ReferenceCharacterDto ref = refOpt.get();
            log.info("Pass A — generating {} required CDI type(s) (async)", requiredItemTypes.size());
            passAFuture = ParallelCalls.submit(
                    () -> ParallelCalls.withRetry(
                            () -> generateRequiredItems(coreConcept, request, language, ref, requiredItemTypes, profile)));
        }

        if (runPassB) {
            final ReferenceCharacterDto refForB = hasReference ? refOpt.get() : null;
            final String ctx = itemContext;
            log.info("Pass B — generating optional equipment for {} type(s) (async)", equipmentTypes.size());
            passBFuture = ParallelCalls.submit(() ->
                    generateEquipmentItems(coreConcept, request, language, equipmentTypes, ctx, profile, refForB)
            );
        }

        // Collect results. Pass A items are mandatory, so its failure propagates;
        // Pass B is best-effort and handles its own errors.
        if (passAFuture != null) {
            List<CreateCharacterResponse.ItemDto> cdiItems = ParallelCalls.await(passAFuture);
            allItems.addAll(cdiItems);
            log.info("Pass A produced {} CDI items", cdiItems.size());
        }
        if (passBFuture != null) {
            List<CreateCharacterResponse.ItemDto> equipItems = ParallelCalls.await(passBFuture);
            allItems.addAll(equipItems);
            log.info("Pass B produced {} equipment items", equipItems.size());
        }

        // ── Fallback: no reference and no equipment filtered — legacy path ─
        if (allItems.isEmpty() && hasBlueprint && offered.isEmpty()) {
            log.info("Falling back to legacy single-pass item generation");
            allItems.addAll(generateLegacyItems(coreConcept, request, language, profile,
                    hasReference ? refOpt.get() : null, itemContext));
        }

        return allItems;
    }

    // ── Pass A helper ─────────────────────────────────────────────────────

    /**
     * Generate all mandatory character-definition items (CDIs).
     * The AI is given an explicit per-type count and a structural example for every
     * required type so it cannot "choose" to skip skills, traits, etc.
     */
    private List<CreateCharacterResponse.ItemDto> generateRequiredItems(
            Map<String, Object> coreConcept,
            CreateCharacterRequest request,
            String language,
            ReferenceCharacterDto ref,
            List<String> requiredTypes,
            SystemProfileDto profile) throws Exception {

        StringBuilder userPrompt = new StringBuilder();
        userPrompt.append("Character Concept:\n");
        userPrompt.append(objectMapper.writeValueAsString(coreConcept)).append("\n\n");

        if (profile != null) {
            userPrompt.append(promptBuilder.buildSystemContext(profile)).append("\n");
        }

        userPrompt.append(promptBuilder.buildRequiredItemTypesContext(ref, requiredTypes));

        userPrompt.append("Generate ALL required items listed above. ");
        userPrompt.append("Use the reference structures as templates: keep the same field names and types, ");
        userPrompt.append("but adapt names, descriptions, and numeric values to fit the character concept.\n");
        userPrompt.append("Respond with a SINGLE JSON array containing ALL required items.");

        String systemPrompt = (profile != null)
                ? promptBuilder.buildItemGenerationPrompt(profile, language)
                : FALLBACK_ITEMS_PROMPT.replace("{language}", language);

        List<CreateCharacterResponse.ItemDto> items = chatClient.prompt()
                .system(systemPrompt)
                .user(u -> u.text("{userPrompt}").param("userPrompt", userPrompt.toString()))
                .tools(ragService)
                .call()
                .entity(new ParameterizedTypeReference<>() {});

        if (items == null) {
            return List.of();
        }
        log.debug("CDI items count: {}", items.size());
        return items;
    }

    // ── Pass B helper ─────────────────────────────────────────────────────

    /**
     * Generate optional equipment items (weapons, armour, gear) for item types
     * that are NOT character-definition items.  Failures are swallowed so that a
     * broken equipment pass never blocks the CDI items.
     */
    private List<CreateCharacterResponse.ItemDto> generateEquipmentItems(
            Map<String, Object> coreConcept,
            CreateCharacterRequest request,
            String language,
            List<CharacterBlueprintDto.ItemTypeDto> equipmentTypes,
            String ragContext,
            SystemProfileDto profile,
            ReferenceCharacterDto ref) {

        try {
            StringBuilder userPrompt = new StringBuilder();
            userPrompt.append("Character Concept:\n");
            userPrompt.append(objectMapper.writeValueAsString(coreConcept)).append("\n\n");

            if (profile != null) {
                userPrompt.append(promptBuilder.buildSystemContext(profile)).append("\n");
            }

            if (ref != null) {
                userPrompt.append(promptBuilder.buildReferenceCharacterContext(ref, "items"));
            }

            userPrompt.append("Available Equipment Types:\n");
            userPrompt.append(objectMapper.writeValueAsString(equipmentTypes)).append("\n\n");

            if (!ragContext.isEmpty()) {
                userPrompt.append("Item Rules from Manuals:\n").append(ragContext).append("\n\n");
            }

            userPrompt.append("Create 1-2 optional equipment items appropriate for this character. ");
            userPrompt.append("Respond with a JSON array.");

            String systemPrompt = (profile != null)
                    ? promptBuilder.buildItemGenerationPrompt(profile, language)
                    : FALLBACK_ITEMS_PROMPT.replace("{language}", language);

            List<CreateCharacterResponse.ItemDto> items = chatClient.prompt()
                    .system(systemPrompt)
                    .user(u -> u.text("{userPrompt}").param("userPrompt", userPrompt.toString()))
                    .tools(ragService)
                    .call()
                    .entity(new ParameterizedTypeReference<>() {});

            if (items == null) {
                return List.of();
            }
            log.debug("Equipment items count: {}", items.size());
            return items;

        } catch (Exception e) {
            log.warn("Optional equipment generation failed (non-fatal): {}", e.getMessage());
            return List.of();
        }
    }

    // ── Legacy fallback (no reference character) ──────────────────────────

    private List<CreateCharacterResponse.ItemDto> generateLegacyItems(
            Map<String, Object> coreConcept,
            CreateCharacterRequest request,
            String language,
            SystemProfileDto profile,
            ReferenceCharacterDto ref,
            String itemContext) throws Exception {

        StringBuilder userPrompt = new StringBuilder();
        userPrompt.append("Character Concept:\n");
        userPrompt.append(objectMapper.writeValueAsString(coreConcept)).append("\n\n");

        if (profile != null) {
            userPrompt.append(promptBuilder.buildSystemContext(profile)).append("\n");
        }

        if (ref != null) {
            userPrompt.append(promptBuilder.buildReferenceCharacterContext(ref, "items"));
            userPrompt.append("IMPORTANT: Your generated items MUST use the EXACT same structure (type, system fields) as the reference items above.\n");
            userPrompt.append("Clone the reference item structures but change names, descriptions, and values to fit the new character concept.\n\n");
        }

        if (request.getBlueprint().getAvailableItems() != null) {
            userPrompt.append("Available Item Types:\n");
            userPrompt.append(objectMapper.writeValueAsString(request.getBlueprint().getAvailableItems())).append("\n\n");
        }

        if (!itemContext.isEmpty()) {
            userPrompt.append("Item Rules from Manuals:\n").append(itemContext).append("\n\n");
        }

        userPrompt.append("Create 2-4 appropriate items for this character.");

        String systemPrompt = (profile != null)
                ? promptBuilder.buildItemGenerationPrompt(profile, language)
                : FALLBACK_ITEMS_PROMPT.replace("{language}", language);

        List<CreateCharacterResponse.ItemDto> items = chatClient.prompt()
                .system(systemPrompt)
                .user(u -> u.text("{userPrompt}").param("userPrompt", userPrompt.toString()))
                .tools(ragService)
                .call()
                .entity(new ParameterizedTypeReference<>() {});

        if (items == null) {
            return List.of();
        }
        log.debug("Legacy items count: {}", items.size());
        return items;
    }

    // ── Utility helpers ───────────────────────────────────────────────────

    /**
     * Extract all unique item types present in the reference character's embedded items.
     * These become the mandatory CDI types for this actor type in this system.
     */
    private List<String> extractRequiredItemTypes(Optional<ReferenceCharacterDto> refOpt) {
        if (refOpt.isEmpty() || refOpt.get().getItems() == null) return List.of();

        // Heuristic: CDI types (skills, traits, powers) usually appear MANY times on a character.
        // Equipment types often appear only once (e.g., one weapon) and should not be treated as mandatory CDI types.
        Map<String, Long> counts = refOpt.get().getItems().stream()
                .map(item -> (String) item.get("type"))
                .filter(Objects::nonNull)
                .collect(Collectors.groupingBy(t -> t, LinkedHashMap::new, Collectors.counting()));

        return counts.entrySet().stream()
                .filter(e -> e.getValue() != null && e.getValue() >= 2)
                .map(Map.Entry::getKey)
                .collect(Collectors.toList());
    }

    /**
     * Return only the blueprint item entries whose type is NOT in the CDI list.
     * These are the optional equipment types for Pass B.
     */
    private List<CharacterBlueprintDto.ItemTypeDto> filterEquipmentTypes(
            List<CharacterBlueprintDto.ItemTypeDto> availableItems, List<String> requiredTypes) {
        if (availableItems == null || availableItems.isEmpty()) return List.of();
        if (requiredTypes.isEmpty()) return availableItems;
        return availableItems.stream()
                .filter(item -> item.getType() != null && !requiredTypes.contains(item.getType()))
                .collect(Collectors.toList());
    }

    /**
     * Build RAG context for a list of equipment item type DTOs.
     */
    private String buildRagContext(List<CharacterBlueprintDto.ItemTypeDto> equipmentTypes, String systemId) {
        List<String> typeNames = equipmentTypes.stream()
                .map(CharacterBlueprintDto.ItemTypeDto::getType)
                .filter(Objects::nonNull)
                .collect(Collectors.toList());

        if (typeNames.isEmpty()) return "";
        try {
            return ragService.searchItemContext(typeNames, systemId, 2);
        } catch (Exception e) {
            log.warn("Failed to retrieve RAG item context: {}", e.getMessage());
            return "";
        }
    }

    private SystemProfileDto resolveProfile(String systemId) {
        return systemProfileService.getProfile(systemId).orElse(null);
    }
}
