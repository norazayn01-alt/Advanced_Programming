import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

// DO NOT MODIFY - test doubles recording exact subsystem call sequences
public final class Fakes {
    public final List<String> log = Collections.synchronizedList(new ArrayList<>());
    public final FakeInventory inventory = new FakeInventory();
    public final FakePayment payment = new FakePayment();
    public final FakeShipping shipping = new FakeShipping();
    public final FakeNotification notification = new FakeNotification();

    public void clearLog() {
        log.clear();
    }

    public List<String> logSnapshot() {
        synchronized (log) {
            return List.copyOf(log);
        }
    }

    public final class FakeInventory implements InventoryService {
        public final Set<String> outOfStockItems = ConcurrentHashMap.newKeySet();
        public volatile String runtimeFailOnItem;

        @Override
        public boolean reserve(String itemId, int quantity) {
            log.add("inventory.reserve:" + itemId + ":" + quantity);
            if (itemId.equals(runtimeFailOnItem)) {
                throw new IllegalStateException("inventory DB crash on " + itemId);
            }
            return !outOfStockItems.contains(itemId);
        }

        @Override
        public void release(String itemId, int quantity) {
            log.add("inventory.release:" + itemId + ":" + quantity);
        }
    }

    public final class FakePayment implements PaymentService {
        public final AtomicInteger chargeCalls = new AtomicInteger();
        public final AtomicInteger seq = new AtomicInteger();
        public volatile String failChargeMessage;
        public volatile String failRefundMessage;
        public volatile RuntimeException runtimeFailCharge;
        public volatile long delayMillis;

        @Override
        public String charge(String customerId, long amountCents) throws PaymentException {
            chargeCalls.incrementAndGet();
            log.add("payment.charge:" + customerId + ":" + amountCents);
            if (delayMillis > 0) {
                try {
                    Thread.sleep(delayMillis);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (runtimeFailCharge != null) {
                throw runtimeFailCharge;
            }
            if (failChargeMessage != null) {
                throw new PaymentException(failChargeMessage);
            }
            return "CHG-" + seq.incrementAndGet();
        }

        @Override
        public void refund(String chargeId) throws PaymentException {
            log.add("payment.refund:" + chargeId);
            if (failRefundMessage != null) {
                throw new PaymentException(failRefundMessage);
            }
        }
    }

    public final class FakeShipping implements ShippingService {
        public final AtomicInteger seq = new AtomicInteger();
        public volatile String failMessage;
        public volatile RuntimeException runtimeFail;
        public volatile long delayMillis;

        @Override
        public String createShipment(String orderId, String address) throws ShippingException {
            log.add("shipping.create:" + orderId + ":" + address);
            if (delayMillis > 0) {
                try {
                    Thread.sleep(delayMillis);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (runtimeFail != null) {
                throw runtimeFail;
            }
            if (failMessage != null) {
                throw new ShippingException(failMessage);
            }
            return "TRK-" + seq.incrementAndGet();
        }
    }

    public final class FakeNotification implements NotificationService {
        public volatile boolean shouldThrow;

        @Override
        public void send(String customerId, String orderId, String trackingNumber) {
            log.add("notify.send:" + customerId + ":" + orderId + ":" + trackingNumber);
            if (shouldThrow) {
                throw new RuntimeException("SMTP unavailable");
            }
        }
    }
}
