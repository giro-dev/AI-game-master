package dev.agiro.masterserver.scene;

import dev.agiro.masterserver.scene.domain.SceneDefinition;
import dev.agiro.masterserver.scene.domain.SceneDefinition.*;
import dev.agiro.masterserver.scene.domain.ScenePlan;
import dev.agiro.masterserver.scene.domain.ScenePlan.Connection;
import dev.agiro.masterserver.scene.geometry.SceneLayoutEngine;
import dev.agiro.masterserver.scene.geometry.ScenePlanNormalizer;
import dev.agiro.masterserver.scene.geometry.SceneValidator;
import dev.agiro.masterserver.scene.pack.ScenePack;
import dev.agiro.masterserver.scene.render.SceneRenderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class SceneLayoutTest {

    private static final ScenePack FANTASY = ScenePlans.pack("fantasy");

    static Stream<ScenePlan> plans() {
        return Stream.of(ScenePlans.tavern(), ScenePlans.crypt("dungeon"), ScenePlans.crypt("cave"), ScenePlans.camp());
    }

    private static SceneDefinition layout(ScenePlan plan, long seed) {
        List<String> warnings = new ArrayList<>();
        return SceneLayoutEngine.layout(ScenePlanNormalizer.normalize(plan, FANTASY, warnings), FANTASY, seed, warnings);
    }

    @ParameterizedTest
    @MethodSource("plans")
    void everySeedGivesAPlayableSceneWithAllCreatures(ScenePlan plan) {
        int creatures = plan.rooms().stream().flatMap(r -> r.creatures().stream()).mapToInt(ScenePlan.Creature::count).sum();
        for (long seed = 0; seed < 100; seed++) {
            SceneDefinition scene = layout(plan, seed);
            assertEquals(List.of(), SceneValidator.validate(scene), "seed " + seed);
            assertEquals(creatures, scene.tokens().size(), "seed " + seed);
        }
    }

    @Test
    void theSameSeedRepeatsTheScene() {
        assertEquals(layout(ScenePlans.tavern(), 5), layout(ScenePlans.tavern(), 5));
        assertNotEquals(layout(ScenePlans.tavern(), 5).walls(), layout(ScenePlans.tavern(), 6).walls());
    }

    @Test
    void doorTypesOfThePlanReachTheScene() {
        List<WallKind> kinds = layout(ScenePlans.tavern(), 1).walls().stream().map(Wall::kind).toList();
        assertTrue(kinds.containsAll(List.of(WallKind.DOOR, WallKind.LOCKED_DOOR, WallKind.SECRET_DOOR, WallKind.WINDOW)));
    }

    @Test
    void lightingFollowsThePlan() {
        // Outdoor areas get light at night too, and dark rooms never do.
        ScenePlan night = new ScenePlan("Yard", "", "outdoor", "night", "yard", List.of(
                ScenePlans.room("yard", "large", true, "bright", List.of()),
                ScenePlans.room("shed", "small", false, "dark", List.of())), List.of(new Connection("yard", "shed", "door")));
        SceneDefinition scene = layout(night, 1);
        assertFalse(scene.lights().isEmpty());
        assertTrue(scene.props().stream().noneMatch(p -> p.roomId().equals("shed")));
        assertEquals(List.of("shed"), scene.rooms().stream().filter(RoomArea::dark).map(RoomArea::id).toList());
    }

    @Test
    void imageMatchesTheGrid() {
        SceneDefinition scene = layout(ScenePlans.camp(), 3);
        var image = SceneRenderer.render(scene, FANTASY);
        assertEquals(scene.grid().columns() * scene.grid().cellSize(), image.getWidth());
        assertEquals(scene.grid().rows() * scene.grid().cellSize(), image.getHeight());
    }

    @Test
    void validatorDetectsASealedRoomAndABadToken() {
        SceneDefinition s = layout(ScenePlans.crypt("dungeon"), 2);
        List<Wall> sealed = s.walls().stream()
                .map(w -> w.kind().isDoor() ? new Wall(w.id(), w.x1(), w.y1(), w.x2(), w.y2(), WallKind.WALL) : w).toList();
        assertFalse(SceneValidator.validate(with(s, sealed, s.tokens())).isEmpty());

        PlacedProp pillar = s.props().stream().filter(PlacedProp::blocking).findFirst().orElseThrow();
        List<Token> onPillar = List.of(new Token("t", "T", pillar.roomId(), pillar.col(), pillar.row(), 1, "hostile", false));
        assertFalse(SceneValidator.validate(with(s, s.walls(), onPillar)).isEmpty());

        List<Wall> leaking = s.walls().stream().filter(w -> w.kind() != WallKind.WALL).toList();
        assertFalse(SceneValidator.validate(with(s, leaking, s.tokens())).isEmpty());
    }

    private static SceneDefinition with(SceneDefinition s, List<Wall> walls, List<Token> tokens) {
        return new SceneDefinition(s.schemaVersion(), s.id(), s.name(), s.description(), s.environment(), s.darkness(),
                s.globalLight(), s.grid(), s.rooms(), walls, s.lights(), s.props(), tokens, s.partyStart());
    }

    @Test
    void normalizerRepairsWhatLlmsGetWrong() {
        ScenePlan messy = new ScenePlan(null, null, "Castle", "noon", "nowhere", List.of(
                new ScenePlan.Room("a", null, null, "gigantic", "lava", null, null, null,
                        List.of(ScenePlans.prop("Fireplace", 1), ScenePlans.prop("jacuzzi", 2)), null),
                new ScenePlan.Room("a", "dup", null, null, null, null, null, null, null, null),
                new ScenePlan.Room("b", "Island", null, null, null, null, null, null, null,
                        List.of(new ScenePlan.Creature("Rat", 99, "angry", 9, null)))),
                List.of(new Connection("a", "missing", "door"), new Connection("a", "a", "door")));
        List<String> warnings = new ArrayList<>();
        ScenePlan plan = ScenePlanNormalizer.normalize(messy, FANTASY, warnings);

        assertEquals("building", plan.environment());
        assertEquals("a", plan.entranceRoomId());
        assertEquals(2, plan.rooms().size());
        assertEquals("hearth", plan.rooms().get(0).props().get(0).type());
        assertEquals(new ScenePlan.Creature("Rat", 8, "neutral", 4, false), plan.rooms().get(1).creatures().get(0));
        assertEquals(List.of(new Connection("a", "b", "door")), plan.connections());
        assertEquals(4, warnings.size());
        assertThrows(IllegalArgumentException.class, () -> ScenePlanNormalizer.normalize(null, FANTASY, warnings));
    }
}
