package dev.agiro.masterserver.scene.geometry;

import dev.agiro.masterserver.scene.domain.ScenePlan;
import dev.agiro.masterserver.scene.domain.ScenePlan.Connection;
import dev.agiro.masterserver.scene.domain.ScenePlan.Creature;
import dev.agiro.masterserver.scene.domain.ScenePlan.Prop;
import dev.agiro.masterserver.scene.domain.ScenePlan.Room;

import java.util.*;

/**
 * Turns whatever the LLM returned into a plan the engine can always lay out: known vocabulary,
 * unique ids, valid references, bounded sizes and every room connected to the entrance.
 */
public final class ScenePlanNormalizer {

    public static final int MAX_ROOMS = 12;
    public static final int MAX_CREATURE_SIZE = 4;
    private static final int MAX_CREATURES = 30;
    private static final Set<String> ENVIRONMENTS = Set.of("building", "dungeon", "cave", "outdoor");
    private static final Set<String> SIZES = Set.of("small", "medium", "large", "huge");
    private static final Set<String> FLOORS = Set.of("wood", "stone", "dirt", "grass", "cave", "sand", "snow", "marble");
    private static final Set<String> LIGHTING = Set.of("bright", "dim", "dark");
    private static final Set<String> TIMES = Set.of("day", "dusk", "night");
    private static final Set<String> DISPOSITIONS = Set.of("hostile", "neutral", "friendly");
    private static final Set<String> CONNECTIONS = Set.of("door", "locked_door", "secret_door", "opening");

    private ScenePlanNormalizer() {
    }

    public static ScenePlan normalize(ScenePlan plan, List<String> warnings) {
        if (plan == null || plan.rooms() == null || plan.rooms().stream().noneMatch(Objects::nonNull)) {
            throw new IllegalArgumentException("The scene plan has no rooms");
        }
        String environment = pick(plan.environment(), ENVIRONMENTS, "building");

        Map<String, Room> rooms = new LinkedHashMap<>();
        int creatureBudget = MAX_CREATURES;
        for (Room raw : plan.rooms()) {
            if (raw == null) continue;
            if (rooms.size() == MAX_ROOMS) {
                warnings.add("Only the first " + MAX_ROOMS + " rooms were kept");
                break;
            }
            String id = raw.id() == null || raw.id().isBlank() ? "room-" + (rooms.size() + 1) : raw.id().trim();
            if (rooms.containsKey(id)) {
                warnings.add("Duplicate room id ignored: " + id);
                continue;
            }
            boolean outdoor = Boolean.TRUE.equals(raw.outdoor())
                    && (environment.equals("outdoor") || environment.equals("building"));
            List<Creature> creatures = new ArrayList<>();
            for (Creature c : orEmpty(raw.creatures())) {
                if (c == null || c.name() == null || c.name().isBlank()) continue;
                int count = Math.min(clamp(c.count(), 1, 1, 8), creatureBudget);
                if (count == 0) break;
                creatureBudget -= count;
                creatures.add(new Creature(c.name().trim(), count, pick(c.disposition(), DISPOSITIONS, "neutral"),
                        clamp(c.size(), 1, 1, MAX_CREATURE_SIZE), Boolean.TRUE.equals(c.hidden())));
            }
            rooms.put(id, new Room(id,
                    raw.name() == null || raw.name().isBlank() ? id : raw.name().trim(),
                    raw.description() == null ? "" : raw.description().trim(),
                    pick(raw.size(), SIZES, "medium"),
                    pick(raw.floor(), FLOORS, defaultFloor(environment, outdoor)),
                    pick(raw.lighting(), LIGHTING, "dim"),
                    outdoor,
                    raw.windows() == null || raw.windows(),
                    normalizeProps(raw, warnings),
                    List.copyOf(creatures)));
        }

        String entrance = rooms.containsKey(plan.entranceRoomId())
                ? plan.entranceRoomId() : rooms.keySet().iterator().next();

        return new ScenePlan(
                plan.title() == null || plan.title().isBlank() ? "Scene" : plan.title().trim(),
                plan.summary() == null ? "" : plan.summary().trim(),
                environment, pick(plan.timeOfDay(), TIMES, "day"), entrance,
                List.copyOf(rooms.values()),
                normalizeConnections(plan, rooms, entrance, environment, warnings));
    }

    private static List<Prop> normalizeProps(Room raw, List<String> warnings) {
        Map<PropType, Integer> counts = new LinkedHashMap<>();
        for (Prop p : orEmpty(raw.props())) {
            if (p == null) continue;
            Optional<PropType> type = PropType.parse(p.type());
            if (type.isEmpty()) {
                warnings.add("Unknown prop ignored: " + p.type());
                continue;
            }
            counts.merge(type.get(), clamp(p.count(), 1, 1, 8), (a, b) -> Math.min(8, a + b));
        }
        return counts.entrySet().stream().map(e -> new Prop(e.getKey().key(), e.getValue())).toList();
    }

    private static List<Connection> normalizeConnections(ScenePlan plan, Map<String, Room> rooms, String entrance,
                                                         String environment, List<String> warnings) {
        List<Connection> result = new ArrayList<>();
        Set<Set<String>> seen = new HashSet<>();
        for (Connection c : orEmpty(plan.connections())) {
            if (c == null || c.from() == null || c.to() == null || c.from().equals(c.to())) continue;
            if (!rooms.containsKey(c.from()) || !rooms.containsKey(c.to())) {
                warnings.add("Connection to an unknown room ignored: " + c.from() + " - " + c.to());
                continue;
            }
            if (!seen.add(Set.of(c.from(), c.to()))) continue;
            result.add(new Connection(c.from(), c.to(),
                    pick(c.type(), CONNECTIONS, environment.equals("cave") ? "opening" : "door")));
        }
        // A room nobody can reach is useless: hook every stray group up to the entrance.
        Set<String> reached = reachable(entrance, result);
        for (String id : rooms.keySet()) {
            if (reached.contains(id)) continue;
            result.add(new Connection(entrance, id, environment.equals("cave") ? "opening" : "door"));
            warnings.add("Room \"" + rooms.get(id).name() + "\" had no way in; connected it to the entrance");
            reached = reachable(entrance, result);
        }
        return List.copyOf(result);
    }

    private static Set<String> reachable(String start, List<Connection> connections) {
        Set<String> seen = new HashSet<>(Set.of(start));
        boolean grew = true;
        while (grew) {
            grew = false;
            for (Connection c : connections) {
                if (seen.contains(c.from()) != seen.contains(c.to())) {
                    seen.add(c.from());
                    seen.add(c.to());
                    grew = true;
                }
            }
        }
        return seen;
    }

    private static String defaultFloor(String environment, boolean outdoor) {
        if (outdoor) return "grass";
        return switch (environment) {
            case "cave" -> "cave";
            case "dungeon" -> "stone";
            default -> "wood";
        };
    }

    private static String pick(String raw, Set<String> allowed, String fallback) {
        if (raw == null) return fallback;
        String key = raw.trim().toLowerCase(Locale.ROOT).replaceAll("[\\s-]+", "_");
        return allowed.contains(key) ? key : fallback;
    }

    private static int clamp(Integer value, int fallback, int min, int max) {
        return value == null ? fallback : Math.max(min, Math.min(max, value));
    }

    private static <T> List<T> orEmpty(List<T> list) {
        return list == null ? List.of() : list;
    }
}
