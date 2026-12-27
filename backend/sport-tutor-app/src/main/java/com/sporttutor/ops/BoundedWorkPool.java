package com.sporttutor.ops;

import java.util.Objects;
import java.util.concurrent.*;
import java.util.function.Supplier;

/**
 * Bulkhead for blocking work with its own I/O deadlines. Never run remote work inline on
 * servlet or scheduler threads. The caller must leave rejected jobs durable for later pickup.
 */
public final class BoundedWorkPool implements AutoCloseable {
  private final ThreadPoolExecutor workers;

  public BoundedWorkPool(String name, int concurrency, int capacity) {
    workers = new ThreadPoolExecutor(concurrency, concurrency, 0, TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<>(capacity), Thread.ofPlatform().name(name + "-", 1).factory(),
        new ThreadPoolExecutor.AbortPolicy());
  }

  /** Rejection is synchronous. Cancelling the observer cannot free a running worker prematurely. */
  public <T> CompletionStage<T> submit(Supplier<T> work) {
    return CompletableFuture.supplyAsync(Objects.requireNonNull(work), workers).minimalCompletionStage();
  }

  @Override
  public void close() {
    // Drain accepted operations. Their own deadlines bound how long an I/O call can occupy a worker.
    workers.close();
  }
}
