package dev.agiro.masterserver.scene.web;

import dev.agiro.masterserver.scene.application.SceneGenerationService;
import dev.agiro.masterserver.scene.application.SceneRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/api/scenes")
@CrossOrigin(origins = "*")
@RequiredArgsConstructor
public class SceneController {

    private final SceneGenerationService sceneGenerationService;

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
