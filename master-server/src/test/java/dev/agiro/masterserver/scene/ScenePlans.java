package dev.agiro.masterserver.scene;

import dev.agiro.masterserver.scene.domain.ScenePlan;
import dev.agiro.masterserver.scene.domain.ScenePlan.*;

import dev.agiro.masterserver.scene.pack.ScenePack;
import dev.agiro.masterserver.scene.pack.ScenePackRepository;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;

/** Realistic plans, one per environment. */
final class ScenePlans {

    private ScenePlans() {
    }

    static ScenePackRepository packs(String externalDir) {
        try {
            return new ScenePackRepository(externalDir);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static ScenePack pack(String id) {
        return packs("").resolve(id, null);
    }

    static Room room(String id, String size, boolean outdoor, String lighting, List<Prop> props, Creature... creatures) {
        return new Room(id, id, "", size, null, lighting, outdoor, true, props, List.of(creatures));
    }

    static Creature creature(String name, int count, String disposition, int size) {
        return new Creature(name, count, disposition, size, false);
    }

    static Prop prop(String type, int count) {
        return new Prop(type, count);
    }

    static ScenePlan tavern() {
        return new ScenePlan("Tavern", "", "building", "dusk", "hall", List.of(
                room("hall", "huge", false, "bright", List.of(prop("table", 4), prop("bar", 1), prop("hearth", 1), prop("barrel", 3), prop("rug", 1)),
                        creature("Innkeeper", 1, "friendly", 1), creature("Bandit", 3, "hostile", 1)),
                room("kitchen", "medium", false, "bright", List.of(prop("hearth", 1), prop("barrel", 2), prop("crate", 2)), creature("Cook", 1, "friendly", 1)),
                room("pantry", "small", false, "dark", List.of(prop("crate", 3), prop("barrel", 3))),
                room("bedroom1", "small", false, "dim", List.of(prop("bed", 1), prop("chest", 1), prop("wardrobe", 1))),
                room("bedroom2", "small", false, "dim", List.of(prop("bed", 2), prop("desk", 1)), creature("Spy", 1, "hostile", 1)),
                room("yard", "large", true, "dim", List.of(prop("tree", 2), prop("cart", 1), prop("well", 1)))),
                List.of(new Connection("hall", "kitchen", "door"), new Connection("kitchen", "pantry", "locked_door"),
                        new Connection("hall", "bedroom1", "door"), new Connection("hall", "bedroom2", "door"),
                        new Connection("bedroom1", "bedroom2", "secret_door"), new Connection("kitchen", "yard", "door")));
    }

    static ScenePlan crypt(String environment) {
        return new ScenePlan("Crypt", "", environment, "night", "entry", List.of(
                room("entry", "medium", false, "dim", List.of(prop("pillar", 4), prop("statue", 2))),
                room("guards", "medium", false, "bright", List.of(prop("table", 1), prop("weapon_rack", 1), prop("bones", 2)), creature("Skeleton", 4, "hostile", 1)),
                room("tombs", "large", false, "dim", List.of(prop("sarcophagus", 4), prop("altar", 1), prop("brazier", 2)), creature("Ogre", 1, "hostile", 2)),
                room("treasure", "small", false, "dark", List.of(prop("chest", 3))),
                room("temple", "huge", false, "dim", List.of(prop("pillar", 6), prop("altar", 1), prop("pool", 1)), creature("Dragon", 1, "hostile", 3))),
                List.of(new Connection("entry", "guards", null), new Connection("entry", "tombs", null), new Connection("tombs", "treasure", "secret_door"),
                        new Connection("tombs", "temple", null), new Connection("guards", "temple", null)));
    }

    static ScenePlan camp() {
        return new ScenePlan("Camp", "", "outdoor", "night", "clearing", List.of(
                room("clearing", "huge", true, "dim", List.of(prop("campfire", 1), prop("tent", 3), prop("tree", 4)), creature("Goblin", 6, "hostile", 1)),
                room("hut", "small", false, "dim", List.of(prop("bed", 1), prop("chest", 1))),
                room("woods", "large", true, "dark", List.of(prop("tree", 8), prop("bush", 6)))),
                List.of(new Connection("clearing", "hut", "door"), new Connection("clearing", "woods", "opening")));
    }
}
