import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Objects;
import java.util.function.Predicate;

/** PART D - a dynamic proxy factory adding retry behavior for any interface. */
public final class Proxies {
    private Proxies() {
    }

    @SuppressWarnings("unchecked")
    public static <T> T withRetry(Class<T> type, T target, int maxAttempts, Predicate<Throwable> retryable) {
        Objects.requireNonNull(type, "type must not be null");
        Objects.requireNonNull(target, "target must not be null");
        Objects.requireNonNull(retryable, "retryable must not be null");
        if (!type.isInterface()) {
            throw new IllegalArgumentException("type must be an interface: " + type.getName());
        }
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be >= 1");
        }

        return (T) Proxy.newProxyInstance(
                type.getClassLoader(),
                new Class<?>[]{type},
                (proxy, method, args) -> invokeWithRetry(proxy, method, args, target, maxAttempts, retryable)
        );
    }

    private static Object invokeWithRetry(
            Object proxy,
            Method method,
            Object[] args,
            Object target,
            int maxAttempts,
            Predicate<Throwable> retryable
    ) throws Throwable {
        if (method.getDeclaringClass() == Object.class) {
            return switch (method.getName()) {
                case "equals" -> proxy == args[0];
                case "hashCode" -> System.identityHashCode(proxy);
                case "toString" -> "Retrying[" + target + "]";
                default -> method.invoke(target, args);
            };
        }

        for (int attempt = 1; ; attempt++) {
            try {
                return method.invoke(target, args);
            } catch (InvocationTargetException e) {
                Throwable cause = e.getTargetException();
                if (cause instanceof Error || attempt >= maxAttempts || !retryable.test(cause)) {
                    throw cause;
                }
            }
        }
    }
}
