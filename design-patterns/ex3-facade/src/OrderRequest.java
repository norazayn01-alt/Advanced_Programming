import java.util.List;

public record OrderRequest(
        String requestId,
        String customerId,
        String address,
        List<OrderItem> items,
        long totalCents
) {
}
