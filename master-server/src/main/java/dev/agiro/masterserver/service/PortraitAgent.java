package dev.agiro.masterserver.service;

import dev.agiro.masterserver.dto.CreateCharacterResponse;
import org.springframework.ai.image.ImageModel;
import org.springframework.ai.image.ImagePrompt;
import org.springframework.ai.openai.OpenAiImageOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.stream.Collectors;

/** Paints the portrait of a generated character from its concept. */
@Service
public class PortraitAgent {

    private static final int MAX_DETAILS = 2500;

    private static final String PROMPT = """
            Portrait of a tabletop role-playing game character: head and shoulders, centred, looking natural, with a simple \
            background that suits the setting. Detailed painted illustration. No text, letters, frames or watermarks.

            Game: %s. Keep clothes, objects and mood true to its setting and period.
            Player's request: %s

            Character:
            %s
            """;

    private final ImageModel imageModel;
    private final SystemProfileService systemProfileService;
    private final OpenAiImageOptions options;

    public PortraitAgent(ImageModel imageModel, SystemProfileService systemProfileService,
                         @Value("${game-master.portraits.model}") String model,
                         @Value("${game-master.portraits.quality}") String quality,
                         @Value("${game-master.portraits.size}") int size) {
        this.imageModel = imageModel;
        this.systemProfileService = systemProfileService;
        this.options = OpenAiImageOptions.builder().model(model).quality(quality).width(size).height(size).build();
    }

    public CreateCharacterResponse.PortraitDto paint(Map<String, Object> concept, String request, String systemId) {
        String image = imageModel.call(new ImagePrompt(prompt(concept, request, systemId), options)).getResult().getOutput().getB64Json();
        if (image == null || image.isBlank()) throw new IllegalStateException("The image model returned no image");
        return new CreateCharacterResponse.PortraitDto("image/png", image);
    }

    private String prompt(Map<String, Object> concept, String request, String systemId) {
        String game = systemProfileService.getProfile(systemId)
                .map(profile -> profile.getSystemTitle())
                .filter(title -> !title.isBlank())
                .orElse(systemId);
        String details = concept.entrySet().stream()
                .filter(entry -> entry.getValue() instanceof String text && !text.isBlank())
                .map(entry -> entry.getKey() + ": " + entry.getValue())
                .collect(Collectors.joining("\n"));
        return PROMPT.formatted(game, request, details.substring(0, Math.min(details.length(), MAX_DETAILS)));
    }
}
