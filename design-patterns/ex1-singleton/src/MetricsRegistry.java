public interface MetricsRegistry {
    void increment(String name);
    long get(String name);
}
