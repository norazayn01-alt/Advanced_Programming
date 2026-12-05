/**
 * Enum-based MetricsRegistry singleton.
 */
public enum EnumMetricsRegistry implements MetricsRegistry {
    INSTANCE;

    private final transient CounterStore counters = new CounterStore();

    EnumMetricsRegistry() {
        ExpensiveInit.simulate(EnumMetricsRegistry.class);
    }

    public static EnumMetricsRegistry getInstance() {
        return INSTANCE;
    }

    @Override
    public void increment(String name) {
        counters.increment(name);
    }

    @Override
    public long get(String name) {
        return counters.get(name);
    }
}
