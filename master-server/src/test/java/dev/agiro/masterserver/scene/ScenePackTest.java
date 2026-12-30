package dev.agiro.masterserver.scene;

import dev.agiro.masterserver.scene.domain.SceneDefinition;
import dev.agiro.masterserver.scene.domain.SceneDefinition.WallKind;
import dev.agiro.masterserver.scene.domain.ScenePlan;
import dev.agiro.masterserver.scene.geometry.SceneLayoutEngine;
import dev.agiro.masterserver.scene.geometry.ScenePlanNormalizer;
import dev.agiro.masterserver.scene.pack.PropSpec;
import dev.agiro.masterserver.scene.pack.ScenePack;
import dev.agiro.masterserver.scene.pack.ScenePackRepository;
import dev.agiro.masterserver.scene.render.SceneRenderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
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
        write("finish", "extends: fantasy\nfinish: { dirt: 3 }\n");
        write("worn", "extends: fantasy\nfinish: { worn: lava }\n");
        write("wall", "extends: fantasy\nwalls: { cave: { texture: rock.jpg } }\n");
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

    /** The finish may change how a scene looks, never where things are, and the same scene is always drawn the same. */
    @Test
    void theFinishOnlyChangesTheImageAndIsRepeatable() throws IOException {
        write("plain", "extends: fantasy-3d\nfinish: ~\n");
        ScenePack worn = ScenePlans.pack("fantasy-3d");
        ScenePack plain = ScenePlans.packs(dir.toString()).resolve("plain", null);
        assertFalse(worn.finish().none());
        assertTrue(plain.finish().none());

        ScenePlan plan = ScenePlanNormalizer.normalize(ScenePlans.tavern(), worn, new ArrayList<>());
        SceneDefinition scene = SceneLayoutEngine.layout(plan, worn, 3, new ArrayList<>());
        assertEquals(scene.walls(), SceneLayoutEngine.layout(plan, plain, 3, new ArrayList<>()).walls());
        int[] first = pixels(SceneRenderer.render(scene, worn));
        assertArrayEquals(first, pixels(SceneRenderer.render(scene, worn)));
        assertFalse(Arrays.equals(first, pixels(SceneRenderer.render(scene, plain))));
    }

    /** Doors are how players read a map, so textured walls must not hide them. */
    @Test
    void doorsStandOutFromTexturedWallsAndSecretOnesDoNot() {
        ScenePack pack = ScenePlans.pack("fantasy-3d");
        for (ScenePlan raw : List.of(ScenePlans.tavern(), ScenePlans.crypt("dungeon"))) {
            SceneDefinition scene = SceneLayoutEngine.layout(ScenePlanNormalizer.normalize(raw, pack, new ArrayList<>()), pack, 3, new ArrayList<>());
            BufferedImage image = SceneRenderer.render(scene, pack);
            double wall = scene.walls().stream().filter(w -> w.kind() == WallKind.WALL).mapToDouble(w -> yellow(image, scene, w)).average().orElseThrow();
            for (SceneDefinition.Wall w : scene.walls()) {
                if (w.kind() == WallKind.DOOR || w.kind() == WallKind.LOCKED_DOOR) {
                    assertTrue(yellow(image, scene, w) > wall + 25, w + " is hard to see");
                }
                if (w.kind() == WallKind.SECRET_DOOR) assertTrue(yellow(image, scene, w) < wall + 25, w + " gives itself away");
            }
        }
    }

    /** How much warmer than blue the middle of a wall is. */
    private static double yellow(BufferedImage image, SceneDefinition scene, SceneDefinition.Wall w) {
        int s = scene.grid().cellSize();
        int cx = (w.x1() + w.x2()) * s / 2;
        int cy = (w.y1() + w.y2()) * s / 2;
        double total = 0;
        int n = 0;
        for (int x = Math.max(0, cx - s / 16); x <= Math.min(image.getWidth() - 1, cx + s / 16); x++) {
            for (int y = Math.max(0, cy - s / 16); y <= Math.min(image.getHeight() - 1, cy + s / 16); y++) {
                int p = image.getRGB(x, y);
                total += (p >> 16 & 0xff) - (p & 0xff);
                n++;
            }
        }
        return total / n;
    }

    private static int[] pixels(BufferedImage image) {
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }
}
