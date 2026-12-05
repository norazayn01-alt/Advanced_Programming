import java.io.Serial;
import java.io.Serializable;

/**
 * Lazy singleton MetricsRegistry using volatile double-checked locking,
 * serialization preservation, reflection defense, and a testing reset hook.
 */
public final class DclMetricsRegistry implements MetricsRegistry, Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    private static volatile DclMetricsRegistry instance;
    private transient final CounterStore counters = new CounterStore();

    private DclMetricsRegistry() {
        if (instance != null) {
            throw new IllegalStateException("DclMetricsRegistry already initialized; use getInstance()");
        }
        ExpensiveInit.simulate(DclMetricsRegistry.class);
    }

    public static DclMetricsRegistry getInstance() {
        DclMetricsRegistry local = instance;
        if (local == null) {
            synchronized (DclMetricsRegistry.class) {
                local = instance;
                if (local == null) {
                    local = new DclMetricsRegistry();
                    instance = local;
                }
            }
        }
        return local;
    }

    /**
     * Stretch: resets the singleton reference for isolated tests.
     */
    public static void resetForTesting() {
        synchronized (DclMetricsRegistry.class) {
            instance = null;
        }
    }

    @Override
    public void increment(String name) {
        counters.increment(name);
    }

    @Override
    public long get(String name) {
        return counters.get(name);
    }

    @Serial
    private Object readResolve() {
        return getInstance();
    }
}
