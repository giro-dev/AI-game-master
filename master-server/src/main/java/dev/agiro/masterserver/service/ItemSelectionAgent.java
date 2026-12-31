package dev.agiro.masterserver.service;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.agiro.masterserver.dto.CreateCharacterRequest;
import dev.agiro.masterserver.dto.CreateCharacterResponse;
import dev.agiro.masterserver.dto.ItemCatalogDto;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

/** Chooses a character's skills, spells, gear... among the ready-made items of the user's compendia. */
@Slf4j
@Service
public class ItemSelectionAgent {

    private static final int MAX_RULES = 15_000;

    private final ChatClient chatClient;
    private final ObjectMapper objectMapper;
    private final SystemProfileService systemProfileService;
    private final SystemAwarePromptBuilder promptBuilder;
    private final RAGService ragService;
    private final Resource systemPrompt;

    /**
     * @param budget   the model's working-out of the points to spend: its sums are better when it writes them first
     * @param standard entries kept as they are
     * @param chosen   entries with values of their own
     */
    @JsonPropertyOrder({"budget", "standard", "chosen"})
    record Selection(String budget, List<Integer> standard, List<Choice> chosen) {
    }

    record Choice(Integer id, Map<String, Object> changes) {
    }

    public ItemSelectionAgent(ChatClient.Builder chatClientBuilder, ObjectMapper objectMapper,
                              SystemProfileService systemProfileService, SystemAwarePromptBuilder promptBuilder,
                              RAGService ragService, ModelRoutingService modelRoutingService,
                              @Value("classpath:/prompts/item_selection_system.txt") Resource systemPrompt) {
        this.chatClient = chatClientBuilder.defaultOptions(modelRoutingService.optionsFor("item-selector")).build();
        this.objectMapper = objectMapper;
        this.systemProfileService = systemProfileService;
        this.promptBuilder = promptBuilder;
        this.ragService = ragService;
        this.systemPrompt = systemPrompt;
    }

    public List<CreateCharacterResponse.ItemDto> select(Map<String, Object> concept, Map<String, Object> systemData,
                                                        CreateCharacterRequest request, String language) throws Exception {
        String prompt = prompt(concept, systemData, request);
        Selection selection = chatClient.prompt()
                .system(s -> s.text(systemPrompt).param("language", language))
                .user(u -> u.text("{prompt}").param("prompt", prompt))
                .call()
                .entity(Selection.class);
        if (selection == null || (selection.standard() == null && selection.chosen() == null)) {
            throw new IllegalStateException("The model gave no item selection");
        }
        log.info("Points for the character's items: {}", selection.budget());
        // Choosing nothing is a valid answer: the lists may only have gear that does not suit the character
        return toItems(request.getItemCatalog(), selection);
    }

    private String prompt(Map<String, Object> concept, Map<String, Object> systemData, CreateCharacterRequest request) throws Exception {
        String systemId = request.getBlueprint().getSystemId();
        StringBuilder prompt = new StringBuilder();
        systemProfileService.getProfile(systemId).ifPresent(profile -> prompt.append(promptBuilder.buildSystemContext(profile)));

        String rules = ragService.searchCharacterCreationContext("skills, abilities and points to spend on them", systemId, request.getWorldId(), 4);
        if (rules != null && !rules.isBlank()) {
            prompt.append("RULES FROM THE MANUALS:\n").append(rules, 0, Math.min(rules.length(), MAX_RULES)).append("\n\n");
        }
        prompt.append("CHARACTER (type \"").append(request.getActorType()).append("\"):\n")
                .append("Player's request: ").append(request.getPrompt()).append('\n')
                .append(objectMapper.writeValueAsString(concept)).append('\n')
                .append(objectMapper.writeValueAsString(systemData)).append("\n\n");
        appendExample(prompt, request.getItemCatalog().example());
        appendLists(prompt, request.getItemCatalog().lists());
        return prompt.toString();
    }

    private void appendExample(StringBuilder prompt, List<ItemCatalogDto.ExampleItem> example) throws Exception {
        if (example == null || example.isEmpty()) return;
        prompt.append("ITEMS OF ANOTHER CHARACTER OF THE SAME TYPE:\n");
        for (var item : example) {
            prompt.append(item.type()).append(": ").append(item.name()).append(' ')
                    .append(objectMapper.writeValueAsString(item.values())).append('\n');
        }
        prompt.append('\n');
    }

    /** Entries are numbered in order across all the lists: shorter and safer to repeat than their ids. */
    private void appendLists(StringBuilder prompt, List<ItemCatalogDto.ItemList> lists) throws Exception {
        int id = 0;
        for (var list : lists) {
            prompt.append("LIST \"").append(list.source()).append("\" (").append(list.label()).append(")\nFields you may change: ");
            prompt.append(list.fields().stream()
                    .map(field -> path(field) + " (" + field.label() + (field.value() == null ? "" : ", now " + field.value()) + ")")
                    .collect(Collectors.joining("; "))).append('\n');
            for (var entry : list.entries()) {
                prompt.append(id++).append(". ").append(entry.name());
                if (entry.values() != null && !entry.values().isEmpty()) {
                    prompt.append(' ').append(objectMapper.writeValueAsString(entry.values()));
                }
                prompt.append('\n');
            }
            prompt.append('\n');
        }
    }

    static List<CreateCharacterResponse.ItemDto> toItems(ItemCatalogDto catalog, Selection selection) {
        Set<Integer> standard = new HashSet<>(Objects.requireNonNullElse(selection.standard(), List.of()));
        Map<Integer, Map<String, Object>> changes = new HashMap<>();
        for (Choice choice : Objects.requireNonNullElse(selection.chosen(), List.<Choice>of())) {
            if (choice != null && choice.id() != null) changes.put(choice.id(), Objects.requireNonNullElse(choice.changes(), Map.of()));
        }

        List<CreateCharacterResponse.ItemDto> items = new ArrayList<>();
        int first = 0;
        for (var list : catalog.lists()) {
            Set<String> common = namesInExample(catalog, list.type());
            Set<String> paths = list.fields().stream().map(ItemSelectionAgent::path).collect(Collectors.toSet());
            for (int i = 0; i < list.entries().size(); i++) {
                Map<String, Object> wanted = changes.get(first + i);
                // The model tends to call the whole list standard; an existing character shows what really is
                if (wanted == null && standard.contains(first + i)
                        && (common.isEmpty() || common.contains(list.entries().get(i).name()))) wanted = Map.of();
                if (wanted == null) continue;
                CreateCharacterResponse.ItemDto item = new CreateCharacterResponse.ItemDto();
                item.setName(list.entries().get(i).name());
                item.setType(list.type());
                item.setSourceUuid(list.entries().get(i).uuid());
                Map<String, Object> system = new LinkedHashMap<>();
                wanted.forEach((path, value) -> {
                    if (value != null && paths.contains(path)) system.put(path, value);
                });
                item.setSystem(system);
                items.add(item);
            }
            first += list.entries().size();
        }
        return items;
    }

    private static Set<String> namesInExample(ItemCatalogDto catalog, String type) {
        return Objects.requireNonNullElse(catalog.example(), List.<ItemCatalogDto.ExampleItem>of()).stream()
                .filter(item -> type.equals(item.type()))
                .map(ItemCatalogDto.ExampleItem::name)
                .collect(Collectors.toSet());
    }

    private static String path(ItemCatalogDto.Field field) {
        return field.path().replaceFirst("^system\\.", "");
    }
}
