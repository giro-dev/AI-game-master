package dev.agiro.masterserver.scene.application;

import dev.agiro.masterserver.scene.domain.SceneDefinition;
import dev.agiro.masterserver.scene.domain.ScenePlan;
import dev.agiro.masterserver.scene.geometry.SceneLayoutEngine;
import dev.agiro.masterserver.scene.geometry.ScenePlanNormalizer;
import dev.agiro.masterserver.scene.pack.ScenePack;
import dev.agiro.masterserver.scene.pack.ScenePackRepository;
import dev.agiro.masterserver.scene.render.SceneRenderer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/** Brief → plan (LLM) → layout, validation and image (deterministic). */
@Slf4j
@Service
@RequiredArgsConstructor
public class SceneGenerationService {

    private final ScenePlannerAgent planner;
    private final ScenePackRepository packs;

    @Value("${game-master.chat.default-language:catalan}")
    private String defaultLanguage;

    public SceneResponse generate(SceneRequest request) {
        boolean replan = request.plan() == null;
        if (replan && (request.prompt() == null || request.prompt().isBlank())) {
            throw new IllegalArgumentException("A scene description is required");
        }
        ScenePack pack = packs.resolve(request.packId(), request.systemId());
        String language = request.language() == null || request.language().isBlank() ? defaultLanguage : request.language();
        ScenePlan raw = replan
                ? planner.plan(request.prompt(), language, request.systemId(), pack, request.actors())
                : request.plan();

        List<String> warnings = new ArrayList<>();
        ScenePlan plan = withKnownSizes(ScenePlanNormalizer.normalize(raw, pack, warnings), request.actors(), warnings);
        // Within JavaScript's safe integers, because the client sends it back.
        long seed = request.seed() != null ? request.seed() : ThreadLocalRandom.current().nextLong(1L << 40);
        SceneDefinition scene = SceneLayoutEngine.layout(plan, pack, seed, warnings);
        log.info("Scene '{}' ({}) laid out: {}x{} cells, {} walls, {} tokens, {} warnings", scene.name(), pack.id(),
                scene.grid().columns(), scene.grid().rows(), scene.walls().size(), scene.tokens().size(), warnings.size());
        return new SceneResponse(SceneResponse.PackInfo.of(pack), plan, seed, scene, "image/jpeg", jpeg(SceneRenderer.render(scene, pack)), warnings);
    }

    /** A creature that is an existing actor reserves that actor's space, whatever the LLM guessed. */
    private static ScenePlan withKnownSizes(ScenePlan plan, List<SceneRequest.ActorRef> actors, List<String> warnings) {
        if (actors == null || actors.isEmpty()) return plan;
        Map<String, Integer> sizes = new HashMap<>();
        for (SceneRequest.ActorRef a : actors) {
            if (a.name() != null && a.size() != null) {
                sizes.put(a.name().trim().toLowerCase(Locale.ROOT), Math.max(1, a.size()));
            }
        }
        int max = ScenePlanNormalizer.MAX_CREATURE_SIZE;
        plan.rooms().stream().flatMap(r -> r.creatures().stream()).map(ScenePlan.Creature::name).distinct().forEach(name -> {
            int size = sizes.getOrDefault(name.toLowerCase(Locale.ROOT), 1);
            if (size > max) {
                warnings.add(name + " takes up " + size + "x" + size + " cells but only " + max + "x" + max
                        + " were reserved: check that it does not overlap walls or furniture");
            }
        });
        List<ScenePlan.Room> rooms = plan.rooms().stream().map(r -> new ScenePlan.Room(r.id(), r.name(), r.description(),
                r.size(), r.floor(), r.lighting(), r.outdoor(), r.windows(), r.props(),
                r.creatures().stream().map(c -> new ScenePlan.Creature(c.name(), c.count(), c.disposition(),
                        Math.min(max, sizes.getOrDefault(c.name().toLowerCase(Locale.ROOT), c.size())), c.hidden())).toList())).toList();
        return new ScenePlan(plan.title(), plan.summary(), plan.environment(), plan.timeOfDay(), plan.entranceRoomId(),
                rooms, plan.connections());
    }

    private static String jpeg(BufferedImage image) {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (var output = ImageIO.createImageOutputStream(bytes)) {
            ImageWriteParam params = writer.getDefaultWriteParam();
            params.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            params.setCompressionQuality(0.88f);
            writer.setOutput(output);
            writer.write(null, new IIOImage(image, null, null), params);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            writer.dispose();
        }
        return Base64.getEncoder().encodeToString(bytes.toByteArray());
    }
}
