package dev.agiro.masterserver.scene.application;

import dev.agiro.masterserver.scene.domain.ScenePlan;
import dev.agiro.masterserver.scene.geometry.ScenePlanNormalizer;
import dev.agiro.masterserver.scene.pack.ScenePack;
import dev.agiro.masterserver.service.ModelRoutingService;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.stream.Collectors;

/** Turns the GM's brief into a {@link ScenePlan}. It never produces coordinates. */
@Service
public class ScenePlannerAgent {

    static final String OPERATION = "scene-planner";
    private static final int MAX_ACTORS = 80;

    private final ChatClient chatClient;
    private final ModelRoutingService modelRoutingService;

    @Value("classpath:/prompts/scene_planner_system.txt")
    private Resource systemPrompt;

    public ScenePlannerAgent(ChatClient.Builder chatClientBuilder, ModelRoutingService modelRoutingService) {
        this.chatClient = chatClientBuilder.defaultOptions(modelRoutingService.optionsFor(OPERATION)).build();
        this.modelRoutingService = modelRoutingService;
    }

    public ScenePlan plan(String brief, String language, String systemId, ScenePack pack, List<SceneRequest.ActorRef> actors) {
        StringBuilder user = new StringBuilder("Scene brief:\n").append(brief.trim()).append("\n");
        if (systemId != null && !systemId.isBlank()) user.append("\nGame system: ").append(systemId).append("\n");
        if (actors != null && !actors.isEmpty()) {
            user.append("\nActors that already exist in the world: ")
                    .append(actors.stream().limit(MAX_ACTORS).map(SceneRequest.ActorRef::name)
                            .collect(Collectors.joining(", ")))
                    .append("\n");
        }
        return modelRoutingService.timed(OPERATION, null, () -> chatClient.prompt()
                .system(s -> s.text(systemPrompt)
                        .param("setting", pack.setting())
                        .param("floors", pack.floorVocabulary())
                        .param("props", pack.propVocabulary())
                        .param("maxRooms", ScenePlanNormalizer.MAX_ROOMS)
                        .param("language", language))
                .user(u -> u.text("{brief}").param("brief", user.toString()))
                .call()
                .entity(ScenePlan.class));
    }
}
