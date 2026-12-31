package dev.agiro.masterserver.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.util.List;

@Data
public class CharacterBlueprintDto {
    private String systemId;
    private String systemVersion;
    private String actorType;
    private Long timestamp;

    // New simplified structure from Foundry (flat array of fields)
    private List<Object> actorFields;
    
    // Legacy structure (nested)
    private ActorBlueprintDto actor;
    private List<ItemTypeDto> availableItems;
    private List<String> constraints;
    private List<FieldDto> coreFields;
    private ExampleDto example;

    @Data
    public static class ActorBlueprintDto {
        private String type;
        private List<FieldDto> fields;
    }

    @Data
    public static class ItemTypeDto {
        private String type;
        private String label;
        private List<FieldDto> fields;
        private Boolean repeatable;
    }

    @Data
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class FieldDto {
        private String path;
        private String type;
        private String label;
        private Boolean required;
        @JsonProperty("default")
        @JsonAlias("defaultValue")
        private Object defaultValue;
        private Object min;
        private Object max;
        private Object choices;
        private Boolean integer;
        /** Content of an array: a type name, or an object of them. */
        private Object element;
    }

    @Data
    public static class ExampleDto {
        private Object actor;
        private List<Object> items;
    }
}

