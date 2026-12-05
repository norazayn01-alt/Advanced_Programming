import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * Thread-safe, per-key non-contending counter store backed by ConcurrentHashMap and LongAdder.
 */
public final class CounterStore {
    private final ConcurrentHashMap<String, LongAdder> counters = new ConcurrentHashMap<>();

    public void increment(String name) {
        Objects.requireNonNull(name, "Counter name must not be null");
        LongAdder adder = counters.get(name);
        if (adder == null) {
            adder = counters.computeIfAbsent(name, k -> new LongAdder());
        }
        adder.increment();
    }

    public long get(String name) {
        Objects.requireNonNull(name, "Counter name must not be null");
        LongAdder adder = counters.get(name);
        return adder == null ? 0L : adder.sum();
    }
}
