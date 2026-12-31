package dev.agiro.masterserver.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.agiro.masterserver.controller.WebSocketController;
import dev.agiro.masterserver.dto.*;
import dev.agiro.masterserver.util.ParallelCalls;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Slf4j
@Service
public class CharacterGenerationService {

    private static final int PORTRAIT_TIMEOUT_SECONDS = 120;

    private final ChatClient chatClient;
    private final ObjectMapper objectMapper;
    private final WebSocketController webSocketController;

    // Specialized agents: concept, fields and items
    private final ConceptAgent conceptAgent;
    private final FieldFillerAgent fieldFillerAgent;
    private final ItemGenerationAgent itemGenerationAgent;
    private final PortraitAgent portraitAgent;

    // Fallback prompts used only when no System Profile is available
    private static final String FALLBACK_CORE_CONCEPT_PROMPT = """
            You are an expert character creator for tabletop RPG systems.
            
            Create a core concept for a character based on the user's description.
            Generate ONLY the essential identity fields.
            
            Respond ONLY with valid JSON:
            {
              "name": "Character Name",
              "concept": "Brief concept (2-3 sentences)",
              "biography": "Background story (3-4 sentences)",
              "description": "Physical/personality description (2-3 sentences)"
            }
            
            Language: {language}
            Be creative and evocative. This concept will be used to fill other fields.
            """;

    private static final String FALLBACK_FILL_FIELDS_PROMPT = """
            You are an expert at filling character sheet fields for tabletop RPG systems.
            
            You will receive:
            1. A character concept
            2. A list of fields to fill
            3. System rules and guidance
            
            CRITICAL RULES:
            - Fill EVERY field in the list
            - Respect field types: "string" for text, "number" for integers, "resource" for numbers
            - Respect min/max constraints strictly
            - If a POINT BUDGET is specified, the values for the constrained fields MUST sum to EXACTLY the required total
            - Before responding, verify the arithmetic: add up all numeric values for budget-constrained groups
            - Distribute values wisely based on the character concept
            - Use the character concept to inform your choices
            
            RESPONSE FORMAT: valid JSON - a flat object with field paths as keys.
            Language: {language}
            """;

    private static final String FALLBACK_ITEMS_PROMPT = """
            You are an expert at creating items for tabletop RPG characters.
            Based on the character concept and available item types, create 2-4 relevant items.
            Respond ONLY with valid JSON array.
            Language: {language}
            """;

    private static final String CHARACTER_EXPLANATION_SYSTEM_PROMPT = """
            You are a Game Master who can read character sheets and describe them narratively.
            
            Given a character's complete data (attributes, items, etc.), provide a compelling narrative description that includes:
            - Physical appearance and personality
            - Background and motivations
            - Notable abilities and skills
            - Equipment and signature items
            - Role in an adventuring party
            
            Language: Respond in {language}
            Style: Write as a Game Master would describe a character to players
            Length: 2-3 paragraphs
            """;

    public CharacterGenerationService(ChatClient.Builder chatClientBuilder,
                                      ObjectMapper objectMapper,
                                      WebSocketController webSocketController,
                                      ConceptAgent conceptAgent,
                                      FieldFillerAgent fieldFillerAgent,
                                      ItemGenerationAgent itemGenerationAgent,
                                      PortraitAgent portraitAgent) {
        this.chatClient = chatClientBuilder
                .defaultOptions(ChatOptions.builder()
                        .model("gpt-4o-mini")
                        .temperature(0.8)
                        .build())
                .build();
        this.objectMapper = objectMapper;
        this.webSocketController = webSocketController;
        this.conceptAgent = conceptAgent;
        this.fieldFillerAgent = fieldFillerAgent;
        this.itemGenerationAgent = itemGenerationAgent;
        this.portraitAgent = portraitAgent;
    }

    /**
     * Generate a character from a prompt and blueprint
     */
    public CreateCharacterResponse generateCharacter(CreateCharacterRequest request) {
        return generateCharacter(request, null);
    }

    /**
     * Generate a character from a prompt and blueprint with WebSocket session
     */
    public CreateCharacterResponse generateCharacter(CreateCharacterRequest request, String sessionId) {
        log.info("Generating {} character: {}", request.getActorType(), request.getPrompt());

        String language = request.getLanguage() != null ? request.getLanguage() : "en";

        try {
            // Step 1: Generate core concept (20% progress)
            sendProgress(sessionId, "Generating character concept...", 20);
            Map<String, Object> coreConcept = conceptAgent.generateCoreConcept(request, language);
            log.info("Generated core concept: {}", coreConcept.get("name"));

            // The portrait only needs the concept, so it is painted while the rest is filled in
            Future<CreateCharacterResponse.PortraitDto> portrait = request.isGeneratePortrait()
                    ? ParallelCalls.submit(() -> portraitAgent.paint(coreConcept, request.getPrompt(), request.getBlueprint().getSystemId()))
                    : null;

            // Step 2: Group and fill fields (40-80% progress) via FieldFillerAgent
            sendProgress(sessionId, "Filling character attributes...", 40);
            Map<String, Object> systemData = fieldFillerAgent.fillFieldsInGroups(
                    coreConcept,
                    request,
                    language,
                    (step, progress) -> sendProgress(sessionId, step, progress)
            );
            log.info("Filled fields after constraint enforcement: {} entries", systemData.size());
            log.debug("System data keys: {}", systemData.keySet());

            // Step 3: Generate items (90% progress) via ItemGenerationAgent
            sendProgress(sessionId, "Choosing skills and items...", 90);
            List<CreateCharacterResponse.ItemDto> items = itemGenerationAgent.generateItems(coreConcept, systemData, request, language);
            log.info("Generated {} items", items.size());

            // Assemble final response
            CreateCharacterResponse response = assembleCharacter(
                coreConcept,
                systemData,
                items,
                request.getActorType()
            );

            if (portrait != null) sendProgress(sessionId, "Painting the portrait...", 95);
            CreateCharacterResponse.PortraitDto painted = awaitPortrait(portrait, response.getCharacter());

            // Send completion notification
            sendProgress(sessionId, "Character generated successfully!", 100);
            if (sessionId != null) {
                CharacterCreationEvent completedEvent = CharacterCreationEvent.builder()
                        .requestId(sessionId)
                        .characterData(response)
                        .characterName(response.getCharacter().getActor().getName())
                        .characterType(request.getActorType())
                        .currentStep("Character generated successfully!")
                        .progress(100)
                        .build();
                
                WebSocketMessage completedMessage = WebSocketMessage.success(
                        WebSocketMessage.MessageType.CHARACTER_GENERATION_COMPLETED,
                        sessionId,
                        completedEvent
                );
                webSocketController.sendCharacterUpdate(sessionId, completedMessage);
            }

            // Only now: the image is too large for the WebSocket notification
            response.getCharacter().setPortrait(painted);
            log.info("Successfully generated character: {}", response.getCharacter().getActor().getName());
            return response;

        } catch (Exception e) {
            log.error("Character generation failed", e);
            
            if (sessionId != null) {
                WebSocketMessage errorMessage = WebSocketMessage.error(
                        WebSocketMessage.MessageType.CHARACTER_GENERATION_FAILED,
                        sessionId,
                        "Failed to generate character: " + e.getMessage()
                );
                webSocketController.sendCharacterUpdate(sessionId, errorMessage);
            }
            
            CreateCharacterResponse errorResponse = new CreateCharacterResponse();
            errorResponse.setSuccess(false);
            errorResponse.setReasoning("Failed to generate character: " + e.getMessage());
            return errorResponse;
        }
    }





    /** A portrait that fails or takes too long never costs the character. */
    private CreateCharacterResponse.PortraitDto awaitPortrait(Future<CreateCharacterResponse.PortraitDto> portrait,
                                                              CreateCharacterResponse.CharacterDataDto character) {
        if (portrait == null) return null;
        try {
            return portrait.get(PORTRAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            character.setPortraitError("Interrupted");
        } catch (TimeoutException e) {
            portrait.cancel(true);
            character.setPortraitError("The image model took too long");
        } catch (ExecutionException e) {
            log.warn("Portrait generation failed", e.getCause());
            character.setPortraitError(e.getCause().getMessage());
        }
        return null;
    }

    /**
     * Assemble final character response from all parts
     */
    private CreateCharacterResponse assembleCharacter(
            Map<String, Object> coreConcept,
            Map<String, Object> systemData,
            List<CreateCharacterResponse.ItemDto> items,
            String actorType) {
        
        CreateCharacterResponse response = new CreateCharacterResponse();
        response.setSuccess(true);
        
        // Build actor — extract name with fallbacks for localized AI responses
        CreateCharacterResponse.ActorDto actor = new CreateCharacterResponse.ActorDto();
        String name = conceptAgent.extractName(coreConcept);
        actor.setName(name);
        actor.setType(actorType);
        actor.setImg("icons/svg/mystery-man.svg");
        log.info("Assembled character name: '{}'", name);
        
        // Build nested system data structure from flat field paths
        Map<String, Object> nestedSystem = buildNestedStructure(systemData);
        log.info("Nested system top-level keys: {}", nestedSystem.keySet());
        actor.setSystem(nestedSystem);
        
        // Build character data
        CreateCharacterResponse.CharacterDataDto characterData = new CreateCharacterResponse.CharacterDataDto();
        characterData.setActor(actor);
        characterData.setItems(items);
        
        response.setCharacter(characterData);
        response.setReasoning("Character generated using multi-step approach with focused field filling");
        
        return response;
    }

    /**
     * Build nested structure from flat field paths. The concept is not merged in: its keys are ours, not the
     * system's, and the field filler already writes it into the fields where it belongs.
     */
    private Map<String, Object> buildNestedStructure(Map<String, Object> flatData) {
        Map<String, Object> nested = new java.util.HashMap<>();
        
        for (Map.Entry<String, Object> entry : flatData.entrySet()) {
            String path = entry.getKey();
            Object value = entry.getValue();
            
            // Remove "system." prefix if present
            if (path.startsWith("system.")) {
                path = path.substring(7);
            }
            
            setNestedValue(nested, path, value);
        }
        
        return nested;
    }

    /**
     * Set a value in a nested map using dot notation
     */
    private void setNestedValue(Map<String, Object> map, String path, Object value) {
        String[] parts = path.split("\\.");
        Map<String, Object> current = map;
        
        for (int i = 0; i < parts.length - 1; i++) {
            String part = parts[i];
            if (!current.containsKey(part)) {
                current.put(part, new java.util.HashMap<String, Object>());
            }
            Object next = current.get(part);
            if (!(next instanceof Map)) {
                // Overwrite if not a map
                next = new java.util.HashMap<String, Object>();
                current.put(part, next);
            }
            current = (Map<String, Object>) next;
        }
        
        current.put(parts[parts.length - 1], value);
    }


    /**
     * Send progress update via WebSocket
     */
    private void sendProgress(String sessionId, String step, int progress) {
        if (sessionId != null) {
            CharacterCreationEvent event = CharacterCreationEvent.builder()
                    .requestId(sessionId)
                    .currentStep(step)
                    .progress(progress)
                    .build();
            
            WebSocketMessage message = WebSocketMessage.success(
                    WebSocketMessage.MessageType.CHARACTER_GENERATION_STARTED,
                    sessionId,
                    event
            );
            webSocketController.sendCharacterUpdate(sessionId, message);
        }
    }

    /**
     * Explain an existing character
     */
    public ExplainCharacterResponse explainCharacter(ExplainCharacterRequest request) {
        log.info("Explaining character for system: {}", request.getSystemId());

        try {
            String characterJson = objectMapper.writeValueAsString(request.getCharacterData());

            String userPrompt = String.format(
                "System: %s\n\nCharacter Data:\n%s\n\nProvide a narrative description of this character.",
                request.getSystemId(),
                characterJson
            );

            String explanation = chatClient.prompt()
                    .system(CHARACTER_EXPLANATION_SYSTEM_PROMPT.replace("{language}", "en"))
                    .user(u -> u.text("{userPrompt}").param("userPrompt", userPrompt))
                    .call()
                    .content();

            ExplainCharacterResponse response = new ExplainCharacterResponse();
            response.setExplanation(explanation);

            return response;

        } catch (Exception e) {
            log.error("Character explanation failed", e);
            ExplainCharacterResponse errorResponse = new ExplainCharacterResponse();
            errorResponse.setExplanation("Failed to explain character: " + e.getMessage());
            return errorResponse;
        }
    }



    /**
     * Validate character data against blueprint constraints.
     * Checks field types, min/max bounds, and required fields.
     */
    public void validateAgainstBlueprint(
            Map<String, Object> characterData,
            CharacterBlueprintDto blueprint,
            ValidateCharacterResponse response) {

        if (blueprint.getActorFields() == null) return;

        for (Object fieldObj : blueprint.getActorFields()) {
            if (!(fieldObj instanceof Map)) continue;
            @SuppressWarnings("unchecked")
            Map<String, Object> field = (Map<String, Object>) fieldObj;

            String path = (String) field.get("path");
            String type = (String) field.get("type");
            Boolean required = (Boolean) field.get("required");

            if (path == null) continue;

            // Resolve value from character data using dot notation
            Object value = resolveNestedValue(characterData, path);

            // Check required
            if (Boolean.TRUE.equals(required) && (value == null || value.toString().isBlank())) {
                response.getErrors().add(new ValidateCharacterResponse.ValidationError(
                        path, "Required field is empty", "error"));
                continue;
            }

            if (value == null) continue;

            // Check numeric constraints
            if (("number".equals(type) || "resource".equals(type)) && value instanceof Number numVal) {
                Object minObj = field.get("min");
                Object maxObj = field.get("max");

                if (minObj instanceof Number min && numVal.doubleValue() < min.doubleValue()) {
                    response.getErrors().add(new ValidateCharacterResponse.ValidationError(
                            path,
                            String.format("Value %s is below minimum %s", numVal, min),
                            "error"));
                }

                if (maxObj instanceof Number max && numVal.doubleValue() > max.doubleValue()) {
                    response.getErrors().add(new ValidateCharacterResponse.ValidationError(
                            path,
                            String.format("Value %s exceeds maximum %s", numVal, max),
                            "error"));
                }
            }
        }
    }

    private Object resolveNestedValue(Map<String, Object> data, String path) {
        String cleanPath = path.startsWith("system.") ? path.substring(7) : path;
        String[] parts = cleanPath.split("\\.");
        Object current = data;

        for (String part : parts) {
            if (current instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> map = (Map<String, Object>) current;
                current = map.get(part);
            } else {
                return null;
            }
        }
        return current;
    }
}

