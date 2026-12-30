package dev.agiro.masterserver.scene.pack;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;

/**
 * Everything that makes a world look like itself: catalogue, materials, lights and mood.
 * Loaded from a folder with a {@code pack.yml}; see {@link ScenePackLoader}.
 *
 * @param setting       what this world is, in words, for the LLM
 * @param systems       Foundry system ids that use this pack unless told otherwise
 * @param ground        floor of the open ground around buildings
 * @param defaultFloors floor per environment when the plan gives none
 * @param finish        wear that makes floors look used instead of tiled
 * @param lights        prop that lights a room, per environment ("outdoor" for open-air rooms)
 */
public record ScenePack(String id, String name, String setting, List<String> systems, String ground,
                        Map<String, FloorStyle> floors, Map<String, String> defaultFloors,
                        Map<String, WallStyle> walls, Map<String, PropSpec> props, Map<String, String> aliases,
                        Map<String, String> lights, Finish finish, Ambient ambient, TokenStyle tokens,
                        Map<String, BufferedImage> images) {

    /** @param cells how many cells one repetition of the texture covers */
    public record FloorStyle(BuiltinFloor draw, String texture, int cells) {
    }

    /**
     * Wall pieces when there are any, else a textured strip, else a plain stroke.
     *
     * @param width   thickness in cells
     * @param texture strip that repeats along the wall and is as tall as the wall is thick
     * @param cells   length in cells of one repetition of the strip
     */
    public record WallStyle(Color color, double width, boolean round, String texture, int cells, Map<String, String> pieces) {
    }

    /**
     * Everything from 0 (off) to 1.
     *
     * @param edges     how ragged the border between open-air floors is
     * @param dirt      grime at the foot of walls
     * @param variation large stains that hide the repetition of the textures
     * @param worn      floor that shows where the ground is trodden, by walls and doors; null for none
     */
    public record Finish(double edges, double dirt, double variation, String worn) {
        public boolean none() {
            return edges == 0 && dirt == 0 && variation == 0 && worn == null;
        }
    }

    /** Final colour pass that ties together art from different sources. 1 and 0 mean unchanged. */
    public record Ambient(double saturation, double contrast, Color tint, double tintStrength) {
        public boolean neutral() {
            return saturation == 1 && contrast == 1 && tintStrength == 0;
        }
    }

    public record TokenStyle(String hostile, String neutral, String friendly, String text, String font, int saturation) {
    }

    private static final String DEFAULT_ENVIRONMENT = "building";

    public Optional<PropSpec> prop(String raw) {
        if (raw == null) return Optional.empty();
        String key = normalize(raw);
        PropSpec spec = props.get(key);
        if (spec == null && key.endsWith("s")) spec = props.get(key.substring(0, key.length() - 1));
        if (spec == null && aliases.containsKey(key)) spec = props.get(aliases.get(key));
        return Optional.ofNullable(spec);
    }

    /** For keys that already went through the normalizer. */
    public PropSpec require(String key) {
        return prop(key).orElseThrow(() -> new IllegalStateException("Prop " + key + " is not in pack " + id));
    }

    public PropSpec lightFor(String environment, boolean outdoor) {
        // A hut in the woods is lit like a building, not like the woods.
        String where = outdoor ? "outdoor" : environment.equals("outdoor") ? DEFAULT_ENVIRONMENT : environment;
        return require(byEnvironment(lights, where));
    }

    public String floorOr(String raw, String environment, boolean outdoor) {
        if (raw != null && floors.containsKey(normalize(raw))) return normalize(raw);
        return outdoor ? ground : byEnvironment(defaultFloors, environment);
    }

    public WallStyle wall(String environment) {
        return byEnvironment(walls, environment);
    }

    public BufferedImage image(String reference) {
        return images.get(reference);
    }

    public String propVocabulary() {
        return String.join(", ", props.keySet());
    }

    public String floorVocabulary() {
        return String.join(", ", new TreeSet<>(floors.keySet()));
    }

    private static <T> T byEnvironment(Map<String, T> map, String environment) {
        T value = map.get(environment);
        return value != null ? value : map.get(DEFAULT_ENVIRONMENT);
    }

    static String normalize(String raw) {
        return raw.trim().toLowerCase(Locale.ROOT).replaceAll("[\\s-]+", "_");
    }
}
