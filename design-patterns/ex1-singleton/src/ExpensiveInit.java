import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

// DO NOT MODIFY - test harness helper that simulates 40ms start-up work and counts initializations
public final class ExpensiveInit {
    private static final ConcurrentHashMap<Class<?>, AtomicInteger> INIT_COUNTS = new ConcurrentHashMap<>();

    private ExpensiveInit() {
    }

    public static void simulate(Class<?> type) {
        INIT_COUNTS.computeIfAbsent(type, k -> new AtomicInteger()).incrementAndGet();
        try {
            Thread.sleep(40);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted during initialization of " + type.getSimpleName(), e);
        }
    }

    public static int count(Class<?> type) {
        AtomicInteger counter = INIT_COUNTS.get(type);
        return counter == null ? 0 : counter.get();
    }
}
