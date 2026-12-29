package dev.agiro.masterserver.scene.web;

import dev.agiro.masterserver.scene.application.SceneGenerationService;
import dev.agiro.masterserver.scene.application.SceneRequest;
import dev.agiro.masterserver.scene.application.SceneResponse.PackInfo;
import dev.agiro.masterserver.scene.pack.ScenePackRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/api/scenes")
@CrossOrigin(origins = "*")
@RequiredArgsConstructor
public class SceneController {

    private final SceneGenerationService sceneGenerationService;
    private final ScenePackRepository packs;

    /** @param suggested pack used for the game system when none is chosen */
    public record PackList(String suggested, List<PackInfo> packs) {
    }

    @GetMapping("/packs")
    public PackList packs(@RequestParam(required = false) String systemId) {
        return new PackList(packs.resolve(null, systemId).id(), packs.all().stream().map(PackInfo::of).toList());
    }

    /** Generates a scene from a brief, or lays out an existing plan again with another seed. */
    @PostMapping("/generate")
    public ResponseEntity<?> generate(@RequestBody SceneRequest request) {
        try {
            return ResponseEntity.ok(sceneGenerationService.generate(request));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", String.valueOf(e.getMessage())));
        } catch (IllegalStateException e) {
            return ResponseEntity.unprocessableEntity().body(Map.of("error", String.valueOf(e.getMessage())));
        } catch (RuntimeException e) {
            log.error("Scene generation failed", e);
            return ResponseEntity.internalServerError().body(Map.of("error", "Scene generation failed: " + e.getMessage()));
        }
    }
}
