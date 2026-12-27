package com.sporttutor.ops;

import static org.junit.jupiter.api.Assertions.*;

import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(10)
class BoundedWorkPoolTest {
  @Test
  void saturationAndObserverTimeoutDoNotExpandConcurrency() throws Exception {
    var running = new CountDownLatch(2);
    var resume = new CountDownLatch(1);
    var completed = new AtomicInteger();
    var pool = new BoundedWorkPool("isolation", 2, 1);
    try (pool) {
      try {
        var tasks = java.util.stream.IntStream.range(0, 2).mapToObj(i -> pool.submit(() -> {
          running.countDown();
          try {
            if (!resume.await(5, TimeUnit.SECONDS)) throw new AssertionError("timeout");
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CompletionException(e);
          }
          return completed.incrementAndGet();
        })).toList();
        assertTrue(running.await(3, TimeUnit.SECONDS));
        var third = pool.submit(() -> Thread.currentThread().getName());
        var observer = tasks.getFirst().toCompletableFuture().orTimeout(40, TimeUnit.MILLISECONDS);
        assertInstanceOf(TimeoutException.class, assertThrows(ExecutionException.class, observer::get).getCause());
        assertThrows(RejectedExecutionException.class, () -> pool.submit(() -> "overflow"));
        assertEquals(0, completed.get());
        resume.countDown();
        assertTrue(third.toCompletableFuture().get().startsWith("isolation-"));
        for (var task : tasks) task.toCompletableFuture().get();
        assertEquals(2, completed.get());
      } finally {
        resume.countDown();
      }
    }
    assertThrows(RejectedExecutionException.class, () -> pool.submit(() -> 1));
  }

  @Test
  void failedTaskIsVisibleAndCapacityRecovers() throws Exception {
    try (var pool = new BoundedWorkPool("test", 1, 1)) {
      var result = pool.submit(() -> { throw new IllegalStateException("test"); });
      assertInstanceOf(IllegalStateException.class,
          assertThrows(ExecutionException.class, () -> result.toCompletableFuture().get()).getCause());
      assertEquals(42, pool.submit(() -> 42).toCompletableFuture().get());
    }
  }

  @Test
  void startBarrierAndCasElectOneOwnerWithinOneProcess() throws Exception {
    var gate = new CountDownLatch(1);
    var ready = new CountDownLatch(32);
    var owner = new AtomicReference<Integer>();
    try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
      var results = java.util.stream.IntStream.range(0, 32).mapToObj(id -> threads.submit(() -> {
        ready.countDown();
        gate.await();
        return owner.compareAndSet(null, id);
      })).toList();
      try {
        assertTrue(ready.await(3, TimeUnit.SECONDS));
      } finally {
        gate.countDown();
      }
      int winners = 0;
      for (var result : results) if (result.get()) winners++;
      assertEquals(1, winners);
      assertTrue(results.get(owner.get()).get());
    }
  }
}
