import java.io.Serial;
import java.io.Serializable;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Lazy singleton MetricsRegistry using the initialization-on-demand holder idiom.
 */
public final class HolderMetricsRegistry implements MetricsRegistry, Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    private static final AtomicBoolean CREATED = new AtomicBoolean(false);
    private transient final CounterStore counters = new CounterStore();

    private HolderMetricsRegistry() {
        if (!CREATED.compareAndSet(false, true)) {
            throw new IllegalStateException("HolderMetricsRegistry already initialized; use getInstance()");
        }
        ExpensiveInit.simulate(HolderMetricsRegistry.class);
    }

    private static final class Holder {
        private static final HolderMetricsRegistry INSTANCE = new HolderMetricsRegistry();
    }

    public static HolderMetricsRegistry getInstance() {
        return Holder.INSTANCE;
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
