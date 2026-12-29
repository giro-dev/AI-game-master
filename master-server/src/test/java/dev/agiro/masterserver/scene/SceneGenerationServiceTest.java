package dev.agiro.masterserver.scene;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.agiro.masterserver.scene.application.*;
import dev.agiro.masterserver.scene.domain.ScenePlan;
import org.junit.jupiter.api.Test;

import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class SceneGenerationServiceTest {

    private final ScenePlannerAgent planner = mock(ScenePlannerAgent.class);
    private final SceneGenerationService service = new SceneGenerationService(planner, ScenePlans.packs(""));

    @Test
    void aBriefBecomesASceneAndCanBeLaidOutAgainWithoutTheLlm() throws Exception {
        when(planner.plan(any(), any(), any(), any(), any())).thenReturn(ScenePlans.tavern());
        SceneResponse first = service.generate(new SceneRequest("A tavern", "catalan", null, null, null, null, null));

        byte[] jpeg = Base64.getDecoder().decode(first.image());
        assertEquals((byte) 0xFF, jpeg[0]);
        assertEquals((byte) 0xD8, jpeg[1]);

        // The client sends the plan back exactly as it got it.
        ObjectMapper mapper = new ObjectMapper();
        ScenePlan returned = mapper.readValue(mapper.writeValueAsString(first.plan()), ScenePlan.class);
        SceneResponse again = service.generate(new SceneRequest(null, null, null, null, returned, first.seed(), null));
        assertEquals(first.scene(), again.scene());
        verify(planner, times(1)).plan(any(), any(), any(), any(), any());
    }

    @Test
    void existingActorsKeepTheirSize() {
        SceneResponse response = service.generate(new SceneRequest(null, null, null, null, ScenePlans.crypt("dungeon"), 1L,
                List.of(new SceneRequest.ActorRef("ogre", 3))));
        assertEquals(3, response.scene().tokens().stream().filter(t -> t.name().equals("Ogre")).findFirst().orElseThrow().size());
    }

    @Test
    void aBriefIsRequired() {
        assertThrows(IllegalArgumentException.class,
                () -> service.generate(new SceneRequest(" ", null, null, null, null, null, null)));
    }
}
