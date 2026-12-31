package dev.agiro.masterserver.scene.pack;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Stream;

/**
 * All packs: the ones shipped with the server ({@code classpath:scene-packs}) and the GM's own
 * ({@code game-master.scenes.packs-dir}), which may extend or replace them.
 */
@Slf4j
@Component
public class ScenePackRepository {

    public static final String DEFAULT_PACK = "fantasy";

    private final Map<String, ScenePack> packs = new TreeMap<>();

    public ScenePackRepository(@Value("${game-master.scenes.packs-dir:}") String externalDir) throws IOException {
        Map<String, ScenePackLoader.Files> sources = new HashMap<>();
        var resolver = new PathMatchingResourcePatternResolver();
        for (Resource manifest : resolver.getResources("classpath*:scene-packs/*/" + ScenePackLoader.MANIFEST)) {
            String[] path = manifest.getURL().getPath().split("/");
            sources.put(path[path.length - 2], file -> {
                Resource resource = manifest.createRelative(file);
                return resource.exists() ? resource.getInputStream() : null;
            });
        }
        Set<String> external = externalPacks(externalDir, sources);

        for (String id : sources.keySet()) {
            try {
                new ScenePackLoader(sources).load(id).ifPresent(pack -> packs.put(id, pack));
            } catch (IllegalStateException e) {
                // A mistake in a pack of our own is a bug; in the GM's folder it must not stop the server.
                if (external.isEmpty()) throw e;
                log.error("Scene pack ignored. {}", e.getMessage());
            }
        }
        if (!packs.containsKey(DEFAULT_PACK)) throw new IllegalStateException("The default scene pack is missing");
        log.info("Scene packs: {}", packs.keySet());
    }

    private static Set<String> externalPacks(String dir, Map<String, ScenePackLoader.Files> sources) throws IOException {
        Set<String> ids = new HashSet<>();
        if (dir == null || dir.isBlank()) return ids;
        if (!Files.isDirectory(Path.of(dir))) {
            log.warn("Scene packs folder not found: {}", dir);
            return ids;
        }
        try (Stream<Path> folders = Files.list(Path.of(dir))) {
            for (Path folder : folders.filter(f -> Files.isRegularFile(f.resolve(ScenePackLoader.MANIFEST))).toList()) {
                String id = folder.getFileName().toString();
                ids.add(id);
                sources.put(id, file -> {
                    Path path = folder.resolve(file);
                    return Files.isRegularFile(path) ? Files.newInputStream(path) : null;
                });
            }
        }
        return ids;
    }

    public Collection<ScenePack> all() {
        return packs.values();
    }

    /** The requested pack, or the one for the game system, or the default. */
    public ScenePack resolve(String packId, String systemId) {
        if (packId != null && !packId.isBlank()) {
            ScenePack pack = packs.get(packId);
            if (pack == null) throw new IllegalArgumentException("Unknown scene pack: " + packId);
            return pack;
        }
        return packs.values().stream()
                .filter(p -> systemId != null && p.systems().stream().anyMatch(systemId::equalsIgnoreCase))
                .findFirst().orElseGet(() -> packs.get(DEFAULT_PACK));
    }
}
