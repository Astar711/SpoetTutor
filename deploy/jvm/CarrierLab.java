import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;

/** JDK 21 mechanism control, deliberately not an HTTP capacity test. */
public class CarrierLab {
  private static final int WIDTH = 8;
  private static final int COUNT = 96;
  private static final Object[] MONITORS = new Object[COUNT];

  enum Wait { FREE, LIMITED, MONITOR }

  record Case(boolean virtual, Wait mode) {}

  public static void main(String[] args) throws Exception {
    if (Runtime.version().feature() != 21
        || Integer.getInteger("jdk.virtualThreadScheduler.parallelism", 0) != WIDTH
        || Integer.getInteger("jdk.virtualThreadScheduler.maxPoolSize", 0) != WIDTH)
      throw new IllegalStateException("Use JDK 21 and pin both scheduler settings to 8");
    Arrays.setAll(MONITORS, i -> new Object());
    var cases = new ArrayList<Case>();
    for (var mode : Wait.values()) {
      cases.add(new Case(false,mode));
      cases.add(new Case(true,mode));
    }
    // Initialize JFR, the scheduler and both executor paths outside the measurement.
    run(new Case(false, Wait.FREE),0);
    run(new Case(true, Wait.FREE),0);
    System.out.println("round,executor,scenario,tasks,wallMs,p95Ms,peakInWait,pinnedEvents");
    for (var c : cases) run(c,1);
    for (var c : cases.reversed()) run(c,2);
  }

  private static void run(Case c, int round) throws Exception {
    var active = new AtomicInteger();
    var peak = new AtomicInteger();
    var downstream = new Semaphore(WIDTH,true);
    var start = new CountDownLatch(1);
    var ready = new CountDownLatch(c.virtual ? COUNT : WIDTH);
    var samples = new long[COUNT];
    var tasks = new ArrayList<Future<Long>>();
    try (var recorder = new Recording();
         var executor = c.virtual ? Executors.newVirtualThreadPerTaskExecutor()
             : Executors.newFixedThreadPool(WIDTH)) {
      recorder.enable("jdk.VirtualThreadPinned").withThreshold(Duration.ofMillis(5));
      recorder.start();
      long epoch;
      try {
        for (int n=0;n<COUNT;n++) {
          final int id = n;
          tasks.add(executor.submit(() -> {
            ready.countDown();
            start.await();
            if (c.mode == Wait.LIMITED) downstream.acquire();
            try {
              if (c.mode == Wait.MONITOR) {
                // Distinct retained locks eliminate competition for a shared monitor.
                synchronized (MONITORS[id]) { pause(active,peak); }
              } else pause(active,peak);
            } finally {
              if (c.mode == Wait.LIMITED) downstream.release();
            }
            return System.nanoTime();
          }));
        }
        if (!ready.await(10,TimeUnit.SECONDS)) throw new TimeoutException("Startup barrier");
      } finally {
        epoch=System.nanoTime();
        start.countDown();
      }
      for (int i=0;i<COUNT;i++) samples[i]=tasks.get(i).get(5,TimeUnit.SECONDS);
      recorder.stop();
      if (round==0) return;
      Arrays.sort(samples);
      if (active.get()!=0 || downstream.availablePermits()!=WIDTH
          || ((!c.virtual || c.mode==Wait.LIMITED) && peak.get()>WIDTH))
        throw new AssertionError("Worker or permit accounting");
      Path file = Files.createTempFile("sport-carrier-", ".jfr");
      try {
        recorder.dump(file);
        var pinned = RecordingFile.readAllEvents(file).stream()
            .filter(e -> e.getEventType().getName().equals("jdk.VirtualThreadPinned")).count();
        System.out.printf(Locale.ROOT,"%d,%s,%s,%d,%.3f,%.3f,%d,%d%n",
            round,c.virtual?"virtual":"platform",c.mode,COUNT,
            (samples[COUNT-1]-epoch)/1e6,(samples[(int)Math.ceil(COUNT*0.95)-1]-epoch)/1e6,
            peak.get(),pinned);
      } finally {
        Files.deleteIfExists(file);
      }
    }
  }

  private static void pause(AtomicInteger active, AtomicInteger peak) throws InterruptedException {
    peak.accumulateAndGet(active.incrementAndGet(), Math::max);
    try { Thread.sleep(25); } finally { active.decrementAndGet(); }
  }
}
