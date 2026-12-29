package dev.agiro.masterserver.scene.application;

import dev.agiro.masterserver.scene.domain.ScenePlan;

import java.util.List;

/**
 * @param prompt the GM's brief; not needed when {@code plan} is given
 * @param plan   a plan from a previous response: lays it out again without calling the LLM
 * @param packId world pack; when absent, the one for {@code systemId}
 * @param seed   repeat a layout; random when absent
 * @param actors world actors the plan may reuse, with their size in cells
 */
public record SceneRequest(String prompt, String language, String systemId, String packId, ScenePlan plan, Long seed,
                           List<ActorRef> actors) {

    public record ActorRef(String name, Integer size) {
    }
}
