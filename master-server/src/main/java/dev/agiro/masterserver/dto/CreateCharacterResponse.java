package dev.agiro.masterserver.dto;

import lombok.Data;

import java.util.Map;

@Data
public class CreateCharacterResponse {
    private CharacterDataDto character;
    private String reasoning;
    private Boolean success;

    @Data
    public static class CharacterDataDto {
        private ActorDto actor;
        private java.util.List<ItemDto> items;
        private PortraitDto portrait;
        /** Why there is no portrait although one was asked for. */
        private String portraitError;
    }

    /** @param image Base64 */
    public record PortraitDto(String mimeType, String image) {
    }

    @Data
    public static class ActorDto {
        private String name;
        private String type;
        private String img;
        private Map<String, Object> system;
    }

    @Data
    public static class ItemDto {
        private String name;
        private String type;
        private String img;
        private Map<String, Object> system;
        /** The ready-made item this one is a copy of; {@code system} then holds only what changes. */
        private String sourceUuid;
    }
}

