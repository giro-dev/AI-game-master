package dev.agiro.masterserver.scene;

import dev.agiro.masterserver.scene.domain.SceneDefinition;
import dev.agiro.masterserver.scene.domain.ScenePlan;
import dev.agiro.masterserver.scene.geometry.SceneLayoutEngine;
import dev.agiro.masterserver.scene.geometry.ScenePlanNormalizer;
import dev.agiro.masterserver.scene.pack.PropSpec;
import dev.agiro.masterserver.scene.pack.ScenePack;
import dev.agiro.masterserver.scene.pack.ScenePackRepository;
import dev.agiro.masterserver.scene.render.SceneRenderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ScenePackTest {

    @TempDir
    Path dir;

    private void write(String id, String yaml) throws IOException {
        Files.createDirectories(dir.resolve(id));
        Files.writeString(dir.resolve(id).resolve("pack.yml"), yaml);
    }

    /** Guards every pack in the repository: whatever it declares can be placed and drawn in every environment. */
    @Test
    void everyBundledPackCanDrawItsWholeCatalogue() {
        for (ScenePack pack : ScenePlans.packs("").all()) {
            for (String environment : List.of("building", "dungeon", "cave", "outdoor")) {
                List<ScenePlan.Room> rooms = new ArrayList<>();
                List<ScenePlan.Connection> connections = new ArrayList<>();
                List<PropSpec> props = List.copyOf(pack.props().values());
                List<String> floors = List.copyOf(pack.floors().keySet());
                int perRoom = (int) Math.ceil(props.size() / 6.0);
                for (int i = 0; i * perRoom < props.size(); i++) {
                    rooms.add(new ScenePlan.Room("r" + i, null, null, "huge", floors.get(i % floors.size()), "bright", false, true,
                            props.subList(i * perRoom, Math.min(props.size(), (i + 1) * perRoom)).stream()
                                    .map(p -> ScenePlans.prop(p.key(), 1)).toList(), List.of()));
                    if (i > 0) connections.add(new ScenePlan.Connection("r" + (i - 1), "r" + i, "door"));
                }
                List<String> warnings = new ArrayList<>();
                ScenePlan plan = ScenePlanNormalizer.normalize(
                        new ScenePlan("All", "", environment, "night", "r0", rooms, connections), pack, warnings);
                SceneDefinition scene = SceneLayoutEngine.layout(plan, pack, 1, warnings);
                assertEquals(List.of(), warnings, pack.id() + " " + environment);
                assertNotNull(SceneRenderer.render(scene, pack));
            }
        }
    }

    @Test
    void theGameSystemSuggestsThePackAndAnExplicitChoiceWins() {
        ScenePackRepository packs = ScenePlans.packs("");
        assertEquals("cthulhu-1920", packs.resolve(null, "CoC7").id());
        assertEquals("fantasy-3d", packs.resolve(null, "dnd5e").id());
        assertEquals("fantasy", packs.resolve(null, "some-other-system").id());
        assertEquals("fantasy", packs.resolve("fantasy", "CoC7").id());
        assertThrows(IllegalArgumentException.class, () -> packs.resolve("nope", null));
        assertTrue(packs.all().stream().noneMatch(p -> p.id().equals("base")), "abstract packs are not offered");
    }

    @Test
    void aNewWorldIsOnlyAFolder() throws IOException {
        write("noir", """
                extends: cthulhu-1920
                name: Noir
                systems: [noir-system]
                props:
                  car: ~
                  sofa: { place: center }
                """);
        ScenePack noir = ScenePlans.packs(dir.toString()).resolve(null, "noir-system");
        ScenePack parent = ScenePlans.pack("cthulhu-1920");

        assertEquals(PropSpec.Place.CENTER, noir.require("sofa").place());
        assertEquals(parent.require("sofa").images(), noir.require("sofa").images(), "inherited art comes from the parent");
        assertTrue(noir.prop("tent").isEmpty());
    }

    @Test
    void aBrokenPackIsIgnoredWithoutAffectingTheRest() throws IOException {
        write("typo", "extends: fantasy\nprosp: {}\n");
        write("missing-image", "extends: fantasy\nprops: { lamp: { images: [lamp.png] } }\n");
        write("escape", "extends: fantasy\nprops: { lamp: { images: [../../secret.png] } }\n");
        write("loop", "extends: loop\n");
        write("dark", "extends: fantasy\nlights: { building: table }\n");
        write("good", "extends: fantasy\n");
        List<String> ids = ScenePlans.packs(dir.toString()).all().stream().map(ScenePack::id).toList();
        assertEquals(List.of("cthulhu-1920", "fantasy", "fantasy-3d", "good"), ids);
    }

    @Test
    void aPlanCanMoveToAnotherWorld() {
        List<String> warnings = new ArrayList<>();
        ScenePlan plan = ScenePlanNormalizer.normalize(ScenePlans.tavern(), ScenePlans.pack("cthulhu-1920"), warnings);
        assertTrue(plan.rooms().get(0).props().stream().anyMatch(p -> p.type().equals("fireplace")), "a hearth becomes a fireplace");
    }
}
