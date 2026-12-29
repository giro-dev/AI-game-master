package dev.agiro.masterserver.scene.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * What a scene contains, without a single coordinate. This is the only thing the LLM
 * decides; positions are always computed by the layout engine.
 *
 * <p>Vocabulary fields are plain strings because LLMs drift from enums;
 * {@code ScenePlanNormalizer} maps them to known values.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ScenePlan(
        String title,
        String summary,
        String environment,
        String timeOfDay,
        String entranceRoomId,
        List<Room> rooms,
        List<Connection> connections) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Room(
            String id,
            String name,
            String description,
            String size,
            String floor,
            String lighting,
            Boolean outdoor,
            Boolean windows,
            List<Prop> props,
            List<Creature> creatures) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Prop(String type, Integer count) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Creature(String name, Integer count, String disposition, Integer size, Boolean hidden) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Connection(String from, String to, String type) {
    }
}
