package dev.agiro.masterserver.util;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class ParallelCallsTest {

    @Test
    void runsCallsConcurrently() throws Exception {
        CountDownLatch bothRunning = new CountDownLatch(2);
        var a = ParallelCalls.submit(() -> { bothRunning.countDown(); return bothRunning.await(5, TimeUnit.SECONDS); });
        var b = ParallelCalls.submit(() -> { bothRunning.countDown(); return bothRunning.await(5, TimeUnit.SECONDS); });
        assertTrue(ParallelCalls.await(a));
        assertTrue(ParallelCalls.await(b));
    }

    @Test
    void failureReachesTheCallerUnwrapped() {
        var failed = ParallelCalls.submit(() -> { throw new IllegalStateException("LLM down"); });
        var ex = assertThrows(IllegalStateException.class, () -> ParallelCalls.await(failed));
        assertEquals("LLM down", ex.getMessage());
    }
}
