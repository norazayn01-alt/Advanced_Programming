import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CyclicBarrier;

// DO NOT MODIFY - self-checking test harness
public class Main {
    public static void main(String[] args) throws Exception {
        testValidation();
        testHappyPath();
        testOutOfStockRollback();
        testPaymentFailureRollback();
        testShippingFailureRefundAndRollback();
        testShippingAndRefundBothFail();
        testNotificationFailureSwallowed();
        testRuntimeExceptionCompensation();
        testIdempotencyAndRetryAfterFailure();
        testConcurrentDuplicatesChargeOnce();
        testDistinctRequestsDoNotBlockEachOther();
        testFacadeDependsOnlyOnInterfaces();
        System.out.println("ex3-facade: ALL CHECKS PASSED");
    }

    private static OrderFacade facade(Fakes f) {
        return new OrderFacade(f.inventory, f.payment, f.shipping, f.notification);
    }

    private static void testValidation() {
        Fakes f = new Fakes();
        OrderFacade o = facade(f);
        assertThrows(IllegalArgumentException.class, () -> o.placeOrder(null), "null request");
        assertThrows(IllegalArgumentException.class,
                () -> o.placeOrder(new OrderRequest("  ", "c1", "addr", List.of(new OrderItem("A", 1)), 100)),
                "blank requestId");
        assertThrows(IllegalArgumentException.class,
                () -> o.placeOrder(new OrderRequest("r1", "c1", "addr", List.of(), 100)),
                "empty items");
        assertThrows(IllegalArgumentException.class,
                () -> o.placeOrder(new OrderRequest("r1", "c1", "addr", List.of(new OrderItem("A", 0)), 100)),
                "quantity <= 0");
        assertThrows(IllegalArgumentException.class,
                () -> o.placeOrder(new OrderRequest("r1", "c1", "addr", List.of(new OrderItem("A", 1)), 0)),
                "totalCents <= 0");
        assertEquals(List.of(), f.logSnapshot(), "validation must throw before any subsystem call");
    }

    private static void testHappyPath() {
        Fakes f = new Fakes();
        OrderResult res = facade(f).placeOrder(new OrderRequest(
                "REQ-1", "CUST-1", "123 Main St",
                List.of(new OrderItem("SKU-1", 2), new OrderItem("SKU-2", 1)), 2500));

        assertEquals(OrderStatus.CONFIRMED, res.status(), "happy path status");
        assertEquals("ORD-REQ-1", res.orderId(), "orderId");
        assertEquals("TRK-1", res.trackingNumber(), "trackingNumber");
        assertEquals(List.of(
                "inventory.reserve:SKU-1:2",
                "inventory.reserve:SKU-2:1",
                "payment.charge:CUST-1:2500",
                "shipping.create:ORD-REQ-1:123 Main St",
                "notify.send:CUST-1:ORD-REQ-1:TRK-1"
        ), f.logSnapshot(), "happy path call sequence");
    }

    private static void testOutOfStockRollback() {
        Fakes f = new Fakes();
        f.inventory.outOfStockItems.add("SKU-3");
        OrderResult res = facade(f).placeOrder(new OrderRequest(
                "REQ-OOS", "CUST-1", "addr",
                List.of(new OrderItem("SKU-1", 1), new OrderItem("SKU-2", 2), new OrderItem("SKU-3", 1)), 500));

        assertEquals(OrderStatus.OUT_OF_STOCK, res.status(), "out of stock status");
        assertEquals(List.of(
                "inventory.reserve:SKU-1:1",
                "inventory.reserve:SKU-2:2",
                "inventory.reserve:SKU-3:1",
                "inventory.release:SKU-2:2",
                "inventory.release:SKU-1:1"
        ), f.logSnapshot(), "out of stock reverse release order without charge");
    }

    private static void testPaymentFailureRollback() {
        Fakes f = new Fakes();
        f.payment.failChargeMessage = "insufficient funds";
        OrderResult res = facade(f).placeOrder(new OrderRequest(
                "REQ-PAY", "CUST-1", "addr",
                List.of(new OrderItem("SKU-1", 1), new OrderItem("SKU-2", 3)), 900));

        assertEquals(OrderStatus.PAYMENT_FAILED, res.status(), "payment failure status");
        if (!res.message().contains("insufficient funds")) {
            throw new AssertionError("message must carry payment cause: " + res.message());
        }
        assertEquals(List.of(
                "inventory.reserve:SKU-1:1",
                "inventory.reserve:SKU-2:3",
                "payment.charge:CUST-1:900",
                "inventory.release:SKU-2:3",
                "inventory.release:SKU-1:1"
        ), f.logSnapshot(), "payment failure reverse release");
    }

    private static void testShippingFailureRefundAndRollback() {
        Fakes f = new Fakes();
        f.shipping.failMessage = "invalid postal code";
        OrderResult res = facade(f).placeOrder(new OrderRequest(
                "REQ-SHP", "CUST-1", "bad-addr",
                List.of(new OrderItem("SKU-1", 1), new OrderItem("SKU-2", 2)), 1200));

        assertEquals(OrderStatus.SHIPPING_FAILED, res.status(), "shipping failure status");
        assertEquals(List.of(
                "inventory.reserve:SKU-1:1",
                "inventory.reserve:SKU-2:2",
                "payment.charge:CUST-1:1200",
                "shipping.create:ORD-REQ-SHP:bad-addr",
                "payment.refund:CHG-1",
                "inventory.release:SKU-2:2",
                "inventory.release:SKU-1:1"
        ), f.logSnapshot(), "shipping failure must refund first then release in reverse");
    }

    private static void testShippingAndRefundBothFail() {
        Fakes f = new Fakes();
        f.shipping.failMessage = "carrier down";
        f.payment.failRefundMessage = "gateway timeout";
        OrderResult res = facade(f).placeOrder(new OrderRequest(
                "REQ-BOTH", "CUST-1", "addr",
                List.of(new OrderItem("SKU-1", 1), new OrderItem("SKU-2", 2)), 1200));

        assertEquals(OrderStatus.SHIPPING_FAILED, res.status(), "shipping+refund fail status");
        if (!res.message().toLowerCase(Locale.ROOT).contains("refund failed")) {
            throw new AssertionError("message must mention 'refund failed': " + res.message());
        }
        assertEquals(List.of(
                "inventory.reserve:SKU-1:1",
                "inventory.reserve:SKU-2:2",
                "payment.charge:CUST-1:1200",
                "shipping.create:ORD-REQ-BOTH:addr",
                "payment.refund:CHG-1",
                "inventory.release:SKU-2:2",
                "inventory.release:SKU-1:1"
        ), f.logSnapshot(), "stock must still be released if refund fails");
    }

    private static void testNotificationFailureSwallowed() {
        Fakes f = new Fakes();
        f.notification.shouldThrow = true;
        OrderResult res = facade(f).placeOrder(new OrderRequest(
                "REQ-NTF", "CUST-1", "addr", List.of(new OrderItem("SKU-1", 1)), 500));

        assertEquals(OrderStatus.CONFIRMED, res.status(), "notification error must not fail order");
        assertEquals("TRK-1", res.trackingNumber(), "tracking number preserved");
    }

    private static void testRuntimeExceptionCompensation() {
        Fakes f = new Fakes();
        f.shipping.runtimeFail = new RuntimeException("NPE in carrier SDK");
        OrderResult res = facade(f).placeOrder(new OrderRequest(
                "REQ-SYS", "CUST-1", "addr",
                List.of(new OrderItem("SKU-1", 1), new OrderItem("SKU-2", 2)), 700));

        assertEquals(OrderStatus.SYSTEM_ERROR, res.status(), "unexpected RuntimeException -> SYSTEM_ERROR");
        assertEquals(List.of(
                "inventory.reserve:SKU-1:1",
                "inventory.reserve:SKU-2:2",
                "payment.charge:CUST-1:700",
                "shipping.create:ORD-REQ-SYS:addr",
                "payment.refund:CHG-1",
                "inventory.release:SKU-2:2",
                "inventory.release:SKU-1:1"
        ), f.logSnapshot(), "runtime exception after charge must refund and release stock");
    }

    private static void testIdempotencyAndRetryAfterFailure() {
        Fakes f = new Fakes();
        OrderFacade o = facade(f);
        OrderRequest req = new OrderRequest("REQ-IDEM", "CUST-1", "addr", List.of(new OrderItem("SKU-1", 1)), 400);

        f.payment.failChargeMessage = "temporary error";
        OrderResult first = o.placeOrder(req);
        assertEquals(OrderStatus.PAYMENT_FAILED, first.status(), "first attempt fails");

        f.payment.failChargeMessage = null;
        f.clearLog();
        OrderResult second = o.placeOrder(req);
        assertEquals(OrderStatus.CONFIRMED, second.status(), "retry after failure must run again and succeed");
        if (f.logSnapshot().isEmpty()) {
            throw new AssertionError("retry after failure must invoke subsystems");
        }

        f.clearLog();
        OrderResult third = o.placeOrder(req);
        assertEquals(second, third, "CONFIRMED result must be replayed");
        assertEquals(List.of(), f.logSnapshot(), "replayed CONFIRMED request must make zero subsystem calls");
    }

    private static void testConcurrentDuplicatesChargeOnce() throws Exception {
        Fakes f = new Fakes();
        f.payment.delayMillis = 60;
        OrderFacade o = facade(f);
        OrderRequest req = new OrderRequest("REQ-CONC", "CUST-1", "addr", List.of(new OrderItem("SKU-1", 1)), 400);

        int threads = 12;
        CyclicBarrier barrier = new CyclicBarrier(threads);
        List<OrderResult> results = Collections.synchronizedList(new ArrayList<>());
        List<Thread> workers = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            Thread t = new Thread(() -> {
                try {
                    barrier.await();
                    results.add(o.placeOrder(req));
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            workers.add(t);
            t.start();
        }
        for (Thread t : workers) {
            t.join();
        }

        assertEquals(1, f.payment.chargeCalls.get(), "concurrent duplicate requestIds must charge exactly once");
        for (OrderResult r : results) {
            assertEquals(OrderStatus.CONFIRMED, r.status(), "all concurrent callers receive CONFIRMED");
        }
    }

    private static void testDistinctRequestsDoNotBlockEachOther() throws Exception {
        Fakes f = new Fakes();
        f.shipping.delayMillis = 150;
        OrderFacade o = facade(f);

        long start = System.currentTimeMillis();
        int threads = 4;
        CyclicBarrier barrier = new CyclicBarrier(threads);
        List<Thread> workers = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            final int id = i;
            Thread t = new Thread(() -> {
                try {
                    barrier.await();
                    OrderResult res = o.placeOrder(new OrderRequest(
                            "REQ-PAR-" + id, "CUST-" + id, "addr", List.of(new OrderItem("SKU-1", 1)), 100));
                    assertEquals(OrderStatus.CONFIRMED, res.status(), "parallel distinct request");
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            workers.add(t);
            t.start();
        }
        for (Thread t : workers) {
            t.join();
        }
        long elapsed = System.currentTimeMillis() - start;
        if (elapsed >= 450) {
            throw new AssertionError("distinct requestIds appear serialized; elapsed=" + elapsed + "ms");
        }
    }

    private static void testFacadeDependsOnlyOnInterfaces() throws Exception {
        Path facadeSource = Path.of("src", "OrderFacade.java");
        if (Files.exists(facadeSource)) {
            String src = Files.readString(facadeSource);
            if (src.contains("Fakes") || src.contains("new Fake")) {
                throw new AssertionError("OrderFacade must depend only on the four subsystem interfaces");
            }
        }
    }

    private static void assertEquals(Object expected, Object actual, String message) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError(message + "\n  expected: " + expected + "\n  actual:   " + actual);
        }
    }

    private static void assertThrows(Class<? extends Throwable> expectedType, Runnable action, String message) {
        try {
            action.run();
        } catch (Throwable t) {
            if (expectedType.isInstance(t)) {
                return;
            }
            throw new AssertionError(message + " | wrong exception type: " + t.getClass().getName(), t);
        }
        throw new AssertionError(message + " | expected " + expectedType.getSimpleName() + " but nothing thrown");
    }
}
