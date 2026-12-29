package dev.agiro.masterserver.scene.application;

import dev.agiro.masterserver.scene.domain.SceneDefinition;
import dev.agiro.masterserver.scene.domain.ScenePlan;

import java.util.List;

/** @param image base64 JPEG drawn from {@code scene} */
public record SceneResponse(ScenePlan plan, long seed, SceneDefinition scene, String imageMimeType, String image,
                            List<String> warnings) {
}
