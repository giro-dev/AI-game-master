package dev.agiro.masterserver.util;

import lombok.extern.slf4j.Slf4j;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Runs blocking LLM calls in parallel on virtual threads, so they never occupy the
 * JVM-wide common pool. Failures reach the caller as the original exception.
 */
@Slf4j
public final class ParallelCalls {

    private static final ExecutorService EXECUTOR = Executors.newVirtualThreadPerTaskExecutor();

    private ParallelCalls() {
    }

    public static <T> Future<T> submit(Callable<T> call) {
        return EXECUTOR.submit(call);
    }

    /** Runs a call again once if it fails: a model's malformed answer is rarely repeated. */
    public static <T> T withRetry(Callable<T> call) throws Exception {
        try {
            return call.call();
        } catch (InterruptedException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Model call failed, trying once more: {}", e.getMessage());
            return call.call();
        }
    }

    public static <T> T await(Future<T> future) throws Exception {
        try {
            return future.get();
        } catch (ExecutionException e) {
            if (e.getCause() instanceof Exception cause) throw cause;
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw e;
        }
    }
}
