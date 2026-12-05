import java.util.Objects;

/**
 * CheckoutService decoupled from global singletons via constructor injection.
 */
public class CheckoutService {
    private final MetricsRegistry metrics;

    public CheckoutService(MetricsRegistry metrics) {
        this.metrics = Objects.requireNonNull(metrics, "metrics must not be null");
    }

    public void complete(String orderId) {
        if (orderId == null || orderId.isBlank()) {
            throw new IllegalArgumentException("orderId must not be blank");
        }
        metrics.increment("checkout.completed");
    }
}
