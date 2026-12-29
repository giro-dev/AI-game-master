package dev.agiro.masterserver.scene.geometry;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/** Props the engine can place and the renderer can draw. Width runs along the wall. */
public enum PropType {
    TABLE(2, 2, Place.CENTER, true),
    LONG_TABLE(4, 2, Place.CENTER, true),
    BAR(4, 1, Place.WALL, true),
    BED(1, 2, Place.WALL, true),
    CHEST(1, 1, Place.WALL, true),
    BARREL(1, 1, Place.CORNER, true),
    CRATE(1, 1, Place.CORNER, true),
    BOOKSHELF(2, 1, Place.WALL, true),
    DESK(2, 1, Place.WALL, true),
    WARDROBE(2, 1, Place.WALL, true),
    WEAPON_RACK(2, 1, Place.WALL, true),
    ANVIL(1, 1, Place.ANY, true),
    THRONE(1, 1, Place.WALL, true),
    ALTAR(2, 1, Place.CENTER, true),
    STATUE(1, 1, Place.ANY, true),
    PILLAR(1, 1, Place.ANY, true),
    SARCOPHAGUS(1, 2, Place.ANY, true),
    CAGE(2, 2, Place.CORNER, true),
    WELL(2, 2, Place.CENTER, true),
    FOUNTAIN(2, 2, Place.CENTER, true),
    CART(2, 1, Place.ANY, true),
    TENT(2, 2, Place.ANY, true),
    TREE(2, 2, Place.ANY, true),
    ROCK(1, 1, Place.ANY, true),
    BUSH(1, 1, Place.ANY, false),
    RUG(3, 2, Place.CENTER, false),
    POOL(3, 2, Place.ANY, false),
    STAIRS(2, 1, Place.WALL, false),
    BONES(1, 1, Place.ANY, false),
    DEBRIS(1, 1, Place.ANY, false),
    HEARTH(2, 1, Place.WALL, true, 4, 8, "#ff9b45", "torch"),
    BRAZIER(1, 1, Place.ANY, true, 4, 8, "#ff9b45", "torch"),
    CAMPFIRE(1, 1, Place.CENTER, true, 5, 10, "#ff8a3c", "torch"),
    CAULDRON(1, 1, Place.ANY, true, 1, 3, "#8ee06a", "fog"),
    CANDELABRA(1, 1, Place.CORNER, false, 2, 5, "#ffd08a", "torch"),
    TORCH(1, 1, Place.WALL, false, 4, 8, "#ffa04d", "torch"),
    GLOWING_MUSHROOMS(1, 1, Place.CORNER, false, 1, 4, "#6fd6c4", "pulse");

    public enum Place {WALL, CENTER, CORNER, ANY}

    private static final Map<String, PropType> ALIASES = Map.ofEntries(
            Map.entry("fireplace", HEARTH), Map.entry("counter", BAR), Map.entry("bar_counter", BAR),
            Map.entry("box", CRATE), Map.entry("shelf", BOOKSHELF), Map.entry("shelves", BOOKSHELF),
            Map.entry("column", PILLAR), Map.entry("tomb", SARCOPHAGUS), Map.entry("coffin", SARCOPHAGUS),
            Map.entry("carpet", RUG), Map.entry("boulder", ROCK), Map.entry("rocks", ROCK),
            Map.entry("lantern", TORCH), Map.entry("candle", CANDELABRA), Map.entry("candles", CANDELABRA),
            Map.entry("rubble", DEBRIS), Map.entry("wagon", CART), Map.entry("fire", CAMPFIRE),
            Map.entry("bonfire", CAMPFIRE), Map.entry("mushrooms", GLOWING_MUSHROOMS),
            Map.entry("water", POOL), Map.entry("pond", POOL), Map.entry("skeleton", BONES));

    public final int width;
    public final int depth;
    public final Place place;
    public final boolean blocking;
    public final double bright;
    public final double dim;
    public final String lightColor;
    public final String animation;
    public final boolean symmetric;

    PropType(int width, int depth, Place place, boolean blocking) {
        this(width, depth, place, blocking, 0, 0, null, null);
    }

    PropType(int width, int depth, Place place, boolean blocking,
             double bright, double dim, String lightColor, String animation) {
        this.width = width;
        this.depth = depth;
        this.place = place;
        this.blocking = blocking;
        this.bright = bright;
        this.dim = dim;
        this.lightColor = lightColor;
        this.animation = animation;
        this.symmetric = List.of("PILLAR", "STATUE", "SARCOPHAGUS", "BRAZIER").contains(name());
    }

    public boolean emitsLight() {
        return dim > 0;
    }

    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Optional<PropType> parse(String raw) {
        if (raw == null) return Optional.empty();
        String key = raw.trim().toLowerCase(Locale.ROOT).replaceAll("[\\s-]+", "_");
        for (PropType type : values()) {
            if (type.key().equals(key) || (type.key() + "s").equals(key)) return Optional.of(type);
        }
        return Optional.ofNullable(ALIASES.get(key));
    }

    public static String vocabulary() {
        return Arrays.stream(values()).map(PropType::key).collect(Collectors.joining(", "));
    }
}
