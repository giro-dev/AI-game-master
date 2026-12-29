package dev.agiro.masterserver.scene.application;

import dev.agiro.masterserver.scene.domain.SceneDefinition;
import dev.agiro.masterserver.scene.domain.ScenePlan;
import dev.agiro.masterserver.scene.pack.ScenePack;

import java.util.List;

/** @param image base64 JPEG drawn from {@code scene} */
public record SceneResponse(PackInfo pack, ScenePlan plan, long seed, SceneDefinition scene, String imageMimeType, String image,
                            List<String> warnings) {

    public record PackInfo(String id, String name, ScenePack.TokenStyle tokens) {
        public static PackInfo of(ScenePack pack) {
            return new PackInfo(pack.id(), pack.name(), pack.tokens());
        }
    }
}
