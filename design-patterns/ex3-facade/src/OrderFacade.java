import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;

/**
 * Facade coordinating inventory, payment, shipping, and notification with
 * reverse compensation and per-requestId concurrency-safe idempotency.
 */
public class OrderFacade {
    private final InventoryService inventory;
    private final PaymentService payment;
    private final ShippingService shipping;
    private final NotificationService notification;

    private final ConcurrentHashMap<String, OrderResult> confirmedResults = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CompletableFuture<OrderResult>> inFlight = new ConcurrentHashMap<>();

    public OrderFacade(
            InventoryService inventory,
            PaymentService payment,
            ShippingService shipping,
            NotificationService notification
    ) {
        this.inventory = Objects.requireNonNull(inventory, "inventory must not be null");
        this.payment = Objects.requireNonNull(payment, "payment must not be null");
        this.shipping = Objects.requireNonNull(shipping, "shipping must not be null");
        this.notification = Objects.requireNonNull(notification, "notification must not be null");
    }

    public OrderResult placeOrder(OrderRequest request) {
        validate(request);

        String requestId = request.requestId();
        OrderResult cached = confirmedResults.get(requestId);
        if (cached != null) {
            return cached;
        }

        while (true) {
            cached = confirmedResults.get(requestId);
            if (cached != null) {
                return cached;
            }

            CompletableFuture<OrderResult> mine = new CompletableFuture<>();
            CompletableFuture<OrderResult> existing = inFlight.putIfAbsent(requestId, mine);
            if (existing != null) {
                try {
                    return existing.get();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Interrupted while waiting for duplicate request " + requestId, e);
                } catch (ExecutionException e) {
                    continue;
                }
            }

            try {
                OrderResult result = executeOrder(request);
                if (result.status() == OrderStatus.CONFIRMED) {
                    confirmedResults.put(requestId, result);
                }
                mine.complete(result);
                return result;
            } catch (Throwable t) {
                mine.completeExceptionally(t);
                throw t;
            } finally {
                inFlight.remove(requestId, mine);
            }
        }
    }

    private OrderResult executeOrder(OrderRequest request) {
        String orderId = "ORD-" + request.requestId();
        List<OrderItem> reserved = new ArrayList<>();
        String chargeId = null;

        try {
            // 1. Reserve every item in order
            for (OrderItem item : request.items()) {
                boolean ok = inventory.reserve(item.itemId(), item.quantity());
                if (!ok) {
                    releaseReverse(reserved);
                    return new OrderResult(OrderStatus.OUT_OF_STOCK, orderId, null,
                            "Item out of stock: " + item.itemId());
                }
                reserved.add(item);
            }

            // 2. Charge payment
            try {
                chargeId = payment.charge(request.customerId(), request.totalCents());
            } catch (PaymentException e) {
                releaseReverse(reserved);
                return new OrderResult(OrderStatus.PAYMENT_FAILED, orderId, null,
                        "Payment failed: " + e.getMessage());
            }

            // 3. Create shipment
            String trackingNumber;
            try {
                trackingNumber = shipping.createShipment(orderId, request.address());
            } catch (ShippingException e) {
                String refundError = compensateChargeAndStock(chargeId, reserved);
                String msg = "Shipping failed: " + e.getMessage();
                if (refundError != null) {
                    msg += "; refund failed: " + refundError;
                }
                return new OrderResult(OrderStatus.SHIPPING_FAILED, orderId, null, msg);
            }

            // 4. Notify customer (best-effort; never fail a confirmed order)
            try {
                notification.send(request.customerId(), orderId, trackingNumber);
            } catch (Exception ignored) {
                // Notification failures are swallowed by contract
            }

            return new OrderResult(OrderStatus.CONFIRMED, orderId, trackingNumber, "Order confirmed");
        } catch (RuntimeException e) {
            String refundError = compensateChargeAndStock(chargeId, reserved);
            String msg = "System error: " + e.getMessage();
            if (refundError != null) {
                msg += "; refund failed: " + refundError;
            }
            return new OrderResult(OrderStatus.SYSTEM_ERROR, orderId, null, msg);
        }
    }

    private String compensateChargeAndStock(String chargeId, List<OrderItem> reserved) {
        String refundError = null;
        if (chargeId != null) {
            try {
                payment.refund(chargeId);
            } catch (Exception e) {
                refundError = e.getMessage();
            }
        }
        releaseReverse(reserved);
        return refundError;
    }

    private void releaseReverse(List<OrderItem> reserved) {
        for (int i = reserved.size() - 1; i >= 0; i--) {
            OrderItem item = reserved.get(i);
            inventory.release(item.itemId(), item.quantity());
        }
    }

    private static void validate(OrderRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("request must not be null");
        }
        if (request.requestId() == null || request.requestId().isBlank()) {
            throw new IllegalArgumentException("requestId must not be blank");
        }
        if (request.items() == null || request.items().isEmpty()) {
            throw new IllegalArgumentException("items must not be empty");
        }
        for (OrderItem item : request.items()) {
            if (item == null || item.itemId() == null || item.itemId().isBlank() || item.quantity() <= 0) {
                throw new IllegalArgumentException("every item must have a non-blank id and quantity > 0");
            }
        }
        if (request.totalCents() <= 0) {
            throw new IllegalArgumentException("totalCents must be > 0");
        }
    }
}
