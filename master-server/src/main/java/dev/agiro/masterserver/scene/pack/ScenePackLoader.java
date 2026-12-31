package dev.agiro.masterserver.scene.pack;

import dev.agiro.masterserver.scene.pack.PropSpec.LightSpec;
import dev.agiro.masterserver.scene.pack.PropSpec.Place;
import dev.agiro.masterserver.scene.pack.ScenePack.*;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.*;

/**
 * Builds packs from their {@code pack.yml} files.
 *
 * <p>{@code extends} merges a pack over its parent key by key, so a child only states what
 * changes; setting a key to {@code ~} removes it. Every reference is checked here, so a broken
 * pack is reported when it loads and not in the middle of a game.
 */
public final class ScenePackLoader {

    public static final String MANIFEST = "pack.yml";
    private static final Set<String> KEYS = Set.of("name", "extends", "abstract", "setting", "systems", "ground", "floors",
            "defaultFloors", "walls", "props", "aliases", "lights", "finish", "ambient", "tokens");
    private static final List<String> WALL_PIECES = List.of("straight", "end", "corner", "tee", "cross",
            "door", "locked_door", "window");

    /** Files of one pack, by path relative to its folder. */
    public interface Files {
        /** @return null when the file does not exist */
        InputStream open(String path) throws IOException;
    }

    private final Map<String, Files> sources;
    private final Map<String, Map<String, Object>> manifests = new HashMap<>();

    public ScenePackLoader(Map<String, Files> sources) {
        this.sources = sources;
    }

    /** @return empty when the pack only exists to be extended */
    public Optional<ScenePack> load(String id) {
        try {
            Map<String, Object> manifest = merged(id, new ArrayDeque<>());
            return Boolean.TRUE.equals(manifest(id).get("abstract")) ? Optional.empty() : Optional.of(build(id, manifest));
        } catch (IOException | RuntimeException e) {
            throw new IllegalStateException("Scene pack '" + id + "': " + e.getMessage(), e);
        }
    }

    // ── Manifests ────────────────────────────────────────────────────────

    private Map<String, Object> merged(String id, Deque<String> chain) throws IOException {
        if (chain.contains(id)) throw new IllegalArgumentException("circular extends: " + chain);
        chain.push(id);
        Map<String, Object> own = manifest(id);
        Object parent = own.get("extends");
        if (parent == null) return own;
        Map<String, Object> inherited = new LinkedHashMap<>(merged(parent.toString(), chain));
        // Removing a prop also removes the aliases the parent had for it.
        Map<String, Object> aliases = new LinkedHashMap<>(map(inherited.get("aliases")));
        map(own.get("props")).forEach((key, value) -> {
            if (value == null) aliases.values().removeIf(key::equals);
        });
        inherited.put("aliases", aliases);
        return merge(inherited, own);
    }

    private Map<String, Object> manifest(String id) throws IOException {
        Map<String, Object> cached = manifests.get(id);
        if (cached != null) return cached;
        Files files = sources.get(id);
        if (files == null) throw new IllegalArgumentException("unknown pack '" + id + "'");
        try (InputStream in = files.open(MANIFEST)) {
            if (in == null) throw new IllegalArgumentException("no " + MANIFEST);
            Map<String, Object> manifest = map(new Yaml(new SafeConstructor(new LoaderOptions())).load(in));
            for (String key : manifest.keySet()) {
                if (!KEYS.contains(key)) throw new IllegalArgumentException("unknown key '" + key + "'");
            }
            qualify(id, manifest);
            manifests.put(id, manifest);
            return manifest;
        }
    }

    /** Marks file names with their pack, because an inherited image lives in the parent's folder. */
    private static void qualify(String id, Map<String, Object> manifest) {
        for (Object prop : map(manifest.get("props")).values()) {
            if (prop == null || !map(prop).containsKey("images")) continue;
            map(prop).put("images", list(map(prop).get("images")).stream().map(f -> id + ":" + f).toList());
        }
        for (Object floor : map(manifest.get("floors")).values()) {
            if (floor != null) map(floor).computeIfPresent("texture", (k, f) -> id + ":" + f);
        }
        for (Object wall : map(manifest.get("walls")).values()) {
            if (wall == null) continue;
            map(wall).computeIfPresent("pieces", (k, f) -> id + ":" + f);
            map(wall).computeIfPresent("texture", (k, f) -> id + ":" + f);
        }
    }

    private static Map<String, Object> merge(Map<String, Object> parent, Map<String, Object> child) {
        Map<String, Object> result = new LinkedHashMap<>(parent);
        child.forEach((key, value) -> {
            if (value == null) result.remove(key);
            else if (value instanceof Map && result.get(key) instanceof Map) result.put(key, merge(map(result.get(key)), map(value)));
            else result.put(key, value);
        });
        return result;
    }

    // ── Pack ─────────────────────────────────────────────────────────────

    private ScenePack build(String id, Map<String, Object> m) throws IOException {
        Map<String, BufferedImage> images = new HashMap<>();

        Map<String, FloorStyle> floors = new LinkedHashMap<>();
        for (var e : map(m.get("floors")).entrySet()) {
            Map<String, Object> f = map(e.getValue());
            String texture = text(f, "texture", null);
            if (texture != null) images.put(texture, image(texture));
            BuiltinFloor draw = f.containsKey("draw") ? constant(BuiltinFloor.class, f.get("draw")) : null;
            check(texture != null || draw != null, "floor '" + e.getKey() + "' needs a texture or draw");
            floors.put(e.getKey(), new FloorStyle(draw, texture, (int) number(f, "cells", 4)));
        }

        Map<String, PropSpec> props = new LinkedHashMap<>();
        for (var e : map(m.get("props")).entrySet()) props.put(e.getKey(), prop(e.getKey(), map(e.getValue()), images));

        Map<String, WallStyle> walls = new HashMap<>();
        for (var e : map(m.get("walls")).entrySet()) {
            Map<String, Object> w = map(e.getValue());
            String texture = text(w, "texture", null);
            if (texture != null) images.put(texture, image(texture));
            walls.put(e.getKey(), new WallStyle(Color.decode(text(w, "color", "#4d3a2a")), number(w, "width", 0.2),
                    Boolean.TRUE.equals(w.get("round")), texture, (int) number(w, "cells", 8), pieces(text(w, "pieces", null), images)));
        }

        Map<String, String> aliases = strings(m.get("aliases"));
        aliases.forEach((from, to) -> check(props.containsKey(to), "alias '" + from + "' points to unknown prop '" + to + "'"));
        Map<String, String> lights = strings(m.get("lights"));
        lights.forEach((where, prop) -> check(props.containsKey(prop) && props.get(prop).emitsLight(),
                "light for '" + where + "' must be a prop that gives light: " + prop));
        Map<String, String> defaultFloors = strings(m.get("defaultFloors"));
        defaultFloors.forEach((where, floor) -> check(floors.containsKey(floor), "unknown floor '" + floor + "'"));
        String ground = text(m, "ground", null);
        check(floors.containsKey(ground), "unknown ground '" + ground + "'");
        for (var required : Map.of("walls", walls, "lights", lights, "defaultFloors", defaultFloors).entrySet()) {
            check(required.getValue().containsKey("building"), required.getKey() + " needs at least 'building'");
        }

        Map<String, Object> f = map(m.get("finish"));
        Finish finish = new Finish(share(f, "edges"), share(f, "dirt"), share(f, "variation"), text(f, "worn", null));
        check(finish.worn() == null || floors.containsKey(finish.worn()), "unknown worn floor '" + finish.worn() + "'");
        Map<String, Object> a = map(m.get("ambient"));
        Map<String, Object> t = map(m.get("tokens"));
        return new ScenePack(id, text(m, "name", id), text(m, "setting", ""),
                list(m.get("systems")).stream().map(String::valueOf).toList(), ground,
                Collections.unmodifiableMap(floors), defaultFloors, walls, Collections.unmodifiableMap(props), aliases, lights, finish,
                new Ambient(number(a, "saturation", 1), number(a, "contrast", 1),
                        Color.decode(text(a, "tint", "#ffffff")), number(a, "tintStrength", 0)),
                new TokenStyle(text(t, "hostile", "#b3322c"), text(t, "neutral", "#c9a13b"), text(t, "friendly", "#3f8f57"),
                        text(t, "text", "#f4ecd8"), text(t, "font", "Signika, sans-serif"), (int) number(t, "saturation", 35)),
                images);
    }

    private PropSpec prop(String key, Map<String, Object> p, Map<String, BufferedImage> images) throws IOException {
        List<Object> size = p.containsKey("size") ? list(p.get("size")) : List.of(1, 1);
        check(size.size() == 2, "prop '" + key + "' needs size: [width, depth]");
        int width = ((Number) size.get(0)).intValue();
        int depth = ((Number) size.get(1)).intValue();
        check(width >= 1 && depth >= 1 && width <= 6 && depth <= 6, "prop '" + key + "' has an impossible size");

        List<String> files = list(p.get("images")).stream().map(String::valueOf).toList();
        for (String file : files) {
            BufferedImage image = image(file);
            double ratio = (double) image.getWidth() / image.getHeight();
            check(Math.abs(ratio * depth / width - 1) < 0.03, file + " must have the proportions " + width + ":" + depth);
            images.put(file, image);
        }
        BuiltinProp draw = p.containsKey("draw") ? constant(BuiltinProp.class, p.get("draw")) : null;
        check(draw != null || !files.isEmpty(), "prop '" + key + "' needs images or draw");

        LightSpec light = null;
        if (p.containsKey("light")) {
            Map<String, Object> l = map(p.get("light"));
            light = new LightSpec(number(l, "bright", 2), number(l, "dim", 4), text(l, "color", "#ffd9a0"), text(l, "animation", null));
            check(light.dim() >= light.bright() && light.dim() > 0, "prop '" + key + "': dim must reach at least as far as bright");
        }
        boolean cover = Boolean.TRUE.equals(p.get("cover"));
        double coverInset = number(p, "coverInset", 0.2);
        check(coverInset >= 0 && coverInset * 2 < Math.min(width, depth), "prop '" + key + "': coverInset leaves nothing to be cover");
        return new PropSpec(key, width, depth, constant(Place.class, p.getOrDefault("place", "any")),
                cover || !Boolean.FALSE.equals(p.get("blocking")), cover, coverInset, Boolean.TRUE.equals(p.get("symmetric")), !Boolean.FALSE.equals(p.get("rotates")),
                Boolean.TRUE.equals(p.get("mounted")), light, draw, files);
    }

    private Map<String, String> pieces(String folder, Map<String, BufferedImage> images) throws IOException {
        Map<String, String> found = new HashMap<>();
        if (folder == null) return found;
        for (String piece : WALL_PIECES) {
            String reference = folder + "/" + piece + ".png";
            BufferedImage image = read(reference);
            if (image == null) continue;
            check(image.getWidth() == image.getHeight(), reference + " must be square (one cell)");
            images.put(reference, image);
            found.put(piece, reference);
        }
        for (String piece : List.of("straight", "end", "corner", "tee", "cross", "door", "window")) {
            check(found.containsKey(piece), "missing wall piece " + folder + "/" + piece + ".png");
        }
        found.putIfAbsent("locked_door", found.get("door"));
        return found;
    }

    private BufferedImage image(String reference) throws IOException {
        BufferedImage image = read(reference);
        check(image != null, "cannot read image " + reference + " (PNG or JPEG)");
        return image;
    }

    private BufferedImage read(String reference) throws IOException {
        int colon = reference.indexOf(':');
        String path = reference.substring(colon + 1);
        check(!path.startsWith("/") && !path.contains("..") && !path.contains("\\"), "illegal path " + path);
        try (InputStream in = sources.get(reference.substring(0, colon)).open(path)) {
            return in == null ? null : ImageIO.read(in);
        }
    }

    // ── YAML helpers ─────────────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return value == null ? new LinkedHashMap<>() : (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object value) {
        return value == null ? List.of() : (List<Object>) value;
    }

    private static Map<String, String> strings(Object value) {
        Map<String, String> result = new HashMap<>();
        map(value).forEach((k, v) -> result.put(k, String.valueOf(v)));
        return result;
    }

    private static String text(Map<String, Object> map, String key, String fallback) {
        Object value = map.get(key);
        return value == null ? fallback : value.toString().trim();
    }

    private static double number(Map<String, Object> map, String key, double fallback) {
        return map.get(key) == null ? fallback : ((Number) map.get(key)).doubleValue();
    }

    private static double share(Map<String, Object> map, String key) {
        double value = number(map, key, 0);
        check(value >= 0 && value <= 1, key + " goes from 0 to 1");
        return value;
    }

    private static <E extends Enum<E>> E constant(Class<E> type, Object value) {
        try {
            return Enum.valueOf(type, value.toString().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("'" + value + "' is not one of " + Arrays.toString(type.getEnumConstants()).toLowerCase(Locale.ROOT));
        }
    }

    private static void check(boolean ok, String problem) {
        if (!ok) throw new IllegalArgumentException(problem);
    }
}
