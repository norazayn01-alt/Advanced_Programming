import java.util.Collections;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Thread-safe registry mapping dialect names to QueryBuilder factories.
 */
public final class QueryBuilders {
    private static final ConcurrentHashMap<String, Supplier<QueryBuilder>> REGISTRY = new ConcurrentHashMap<>();

    static {
        register("postgres", PostgresQueryBuilder::new);
        register("oracle", OracleQueryBuilder::new);
        register("sqlserver", SqlServerQueryBuilder::new);
    }

    private QueryBuilders() {
    }

    /**
     * Registers a factory under the normalized (trimmed, lower-case) dialect name.
     */
    public static void register(String name, Supplier<QueryBuilder> factory) {
        String key = normalize(name);
        Objects.requireNonNull(factory, "factory must not be null");
        REGISTRY.put(key, factory);
    }

    /**
     * Returns a new QueryBuilder instance for the given dialect name.
     */
    public static QueryBuilder forName(String name) {
        String key = normalize(name);
        Supplier<QueryBuilder> factory = REGISTRY.get(key);
        if (factory == null) {
            throw new IllegalArgumentException("Unknown SQL dialect: " + name);
        }
        return Objects.requireNonNull(factory.get(), "Registered factory returned null for: " + key);
    }

    /**
     * Returns an unmodifiable snapshot of registered dialect names.
     */
    public static Set<String> names() {
        return Collections.unmodifiableSet(new TreeSet<>(REGISTRY.keySet()));
    }

    private static String normalize(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("dialect name must not be null or blank");
        }
        return name.trim().toLowerCase(Locale.ROOT);
    }
}
