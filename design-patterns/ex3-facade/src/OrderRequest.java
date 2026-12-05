import java.util.List;

// DO NOT MODIFY
public record OrderRequest(
        String requestId,
        String customerId,
        String address,
        List<OrderItem> items,
        long totalCents
) {
}
