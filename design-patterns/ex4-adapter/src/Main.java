import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import java.util.stream.Stream;

// DO NOT MODIFY - self-checking test harness
public class Main {
    public static void main(String[] args) throws Exception {
        testGeocoderFormattingAndUnits();
        testGeocoderErrorMapping();
        testGeocoderNullAndAsyncFailures();
        testGeocoderConcurrencyNonBlockingAndNonReentrant();
        testGeocoderTimeoutOnLostResponse();
        testGeocoderStretchLocateAll();
        testCursorMappingAndLaziness();
        testCursorSingleUse();
        testCursorCloseOnExhaustionAndIdempotency();
        testCursorStreamShortCircuitAndClose();
        System.out.println("ex4-adapter: ALL CHECKS PASSED");
    }

    private static void testGeocoderFormattingAndUnits() throws Exception {
        LegacyGeocoder legacy = new LegacyGeocoder();
        legacy.registerLocation("10 DOWNING ST,LONDON,UK", 51.503363, -0.127625);

        try (LegacyGeocoderAdapter adapter = new LegacyGeocoderAdapter(legacy, Duration.ofSeconds(1))) {
            Coordinates coords = adapter.locate(new Address("  10, Downing St ", " London, ", " uk ")).get();
            assertNear(51.503363, coords.latitude(), 1e-6, "latitude degrees");
            assertNear(-0.127625, coords.longitude(), 1e-6, "longitude degrees");
        }
    }

    private static void testGeocoderErrorMapping() {
        LegacyGeocoder legacy = new LegacyGeocoder();
        legacy.forceError("A,B,US", 429, "TOO_MANY_REQUESTS RETRY_AFTER=7");
        legacy.forceError("C,D,US", 429, "TOO_MANY_REQUESTS");
        legacy.forceError("E,F,US", 503, "BACKEND_DOWN");

        try (LegacyGeocoderAdapter adapter = new LegacyGeocoderAdapter(legacy, Duration.ofSeconds(1))) {
            Throwable err404 = expectFutureFailure(adapter.locate(new Address("unknown", "city", "us")));
            assertInstanceOf(AddressNotFoundException.class, err404, "404 -> AddressNotFoundException");

            Throwable err429 = expectFutureFailure(adapter.locate(new Address("a", "b", "us")));
            assertInstanceOf(RateLimitedException.class, err429, "429 -> RateLimitedException");
            assertEquals(7, ((RateLimitedException) err429).retryAfterSeconds(), "RETRY_AFTER=7");

            Throwable err429Default = expectFutureFailure(adapter.locate(new Address("c", "d", "us")));
            assertInstanceOf(RateLimitedException.class, err429Default, "429 default");
            assertEquals(1, ((RateLimitedException) err429Default).retryAfterSeconds(), "default retryAfter=1");

            Throwable err503 = expectFutureFailure(adapter.locate(new Address("e", "f", "us")));
            assertInstanceOf(GeoServiceException.class, err503, "503 -> GeoServiceException");
            if (!err503.getMessage().contains("503")) {
                throw new AssertionError("503 message must include status code: " + err503.getMessage());
            }
        }
    }

    private static void testGeocoderNullAndAsyncFailures() {
        LegacyGeocoder legacy = new LegacyGeocoder();
        try (LegacyGeocoderAdapter adapter = new LegacyGeocoderAdapter(legacy, Duration.ofSeconds(1))) {
            assertThrows(NullPointerException.class, () -> adapter.locate(null), "locate(null) throws NPE immediately");

            CompletableFuture<Coordinates> badFieldFuture = adapter.locate(new Address(null, "City", "US"));
            Throwable err = expectFutureFailure(badFieldFuture);
            assertInstanceOf(GeoServiceException.class, err, "null field fails through returned future");
        }
    }

    private static void testGeocoderConcurrencyNonBlockingAndNonReentrant() throws Exception {
        LegacyGeocoder legacy = new LegacyGeocoder();
        legacy.setSimulatedLatencyMillis(25);
        int count = 16;
        for (int i = 0; i < count; i++) {
            legacy.registerLocation("ST" + i + ",CITY,US", 40.0 + i * 0.01, -74.0);
        }

        try (LegacyGeocoderAdapter adapter = new LegacyGeocoderAdapter(legacy, Duration.ofSeconds(2))) {
            long submitStart = System.currentTimeMillis();
            CyclicBarrier barrier = new CyclicBarrier(count);
            List<CompletableFuture<Coordinates>> futures = new ArrayList<>();
            List<Thread> callers = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                final int idx = i;
                Thread t = new Thread(() -> {
                    try {
                        barrier.await();
                        CompletableFuture<Coordinates> f = adapter.locate(new Address("st" + idx, "city", "us"));
                        synchronized (futures) {
                            futures.add(f);
                        }
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                });
                callers.add(t);
                t.start();
            }
            for (Thread t : callers) {
                t.join();
            }
            long submitElapsed = System.currentTimeMillis() - submitStart;
            if (submitElapsed >= 200) {
                throw new AssertionError("locate() must not block calling threads; submitElapsed=" + submitElapsed + "ms");
            }

            CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join();
            assertEquals(0, legacy.concurrencyViolations(), "must never violate non-re-entrant rule");
            assertEquals(count, legacy.callCount(), "all 16 requests executed");
        }
    }

    private static void testGeocoderTimeoutOnLostResponse() throws Exception {
        LegacyGeocoder legacy = new LegacyGeocoder();
        legacy.setSimulatedLatencyMillis(5);
        legacy.forceDrop("LOST ST,NOWHERE,XX");
        legacy.registerLocation("OK ST,HERE,US", 10.0, 20.0);

        try (LegacyGeocoderAdapter adapter = new LegacyGeocoderAdapter(legacy, Duration.ofMillis(80))) {
            Throwable timeoutErr = expectFutureFailure(adapter.locate(new Address("Lost St", "Nowhere", "XX")));
            assertInstanceOf(GeoServiceException.class, timeoutErr, "timeout -> GeoServiceException");
            if (!timeoutErr.getMessage().toLowerCase().contains("timed out")) {
                throw new AssertionError("timeout message must contain 'timed out': " + timeoutErr.getMessage());
            }

            // Subsequent requests must still succeed after a dropped response
            Coordinates ok = adapter.locate(new Address("Ok St", "Here", "US")).get();
            assertNear(10.0, ok.latitude(), 1e-6, "post-timeout latitude");
        }
    }

    private static void testGeocoderStretchLocateAll() {
        LegacyGeocoder legacy = new LegacyGeocoder();
        legacy.setSimulatedLatencyMillis(5);
        for (int i = 0; i < 6; i++) {
            legacy.registerLocation("S" + i + ",C,US", 1.0 + i, 2.0 + i);
        }

        AtomicInteger pulled = new AtomicInteger();
        try (LegacyGeocoderAdapter adapter = new LegacyGeocoderAdapter(legacy, Duration.ofSeconds(1))) {
            Stream<Address> input = IntStream.range(0, 6)
                    .peek(i -> pulled.incrementAndGet())
                    .mapToObj(i -> new Address("S" + i, "C", "US"));
            List<Coordinates> coords = adapter.locateAll(input).limit(2).toList();
            assertEquals(2, coords.size(), "locateAll limit(2)");
            if (pulled.get() > 4) {
                throw new AssertionError("locateAll pulled too eagerly with back-pressure window=3: pulled=" + pulled.get());
            }
            assertEquals(0, legacy.concurrencyViolations(), "locateAll respects non-re-entrant limit");
        }
    }

    private static void testCursorMappingAndLaziness() {
        LegacyRecordCursor cursor = new LegacyRecordCursor(List.of(
                new LegacyRecord(7, "  record-7  "),
                new LegacyRecord(42, "alpha")
        ));
        try (CursorAdapter adapter = new CursorAdapter(cursor)) {
            assertEquals(0, cursor.fetchedCount(), "lazy: nothing fetched before iteration");
            var it = adapter.iterator();
            assertEquals(0, cursor.fetchedCount(), "lazy: iterator() fetches nothing");
            if (!it.hasNext() || !it.hasNext()) {
                throw new AssertionError("expected hasNext() == true");
            }
            assertEquals(0, cursor.fetchedCount(), "hasNext() must never consume a record");
            assertEquals(new Entry("E-00007", "record-7"), it.next(), "formatted Entry #1");
            assertEquals(1, cursor.fetchedCount(), "fetchedCount after 1 next()");
            assertEquals(new Entry("E-00042", "alpha"), it.next(), "formatted Entry #2");
            if (it.hasNext()) {
                throw new AssertionError("expected hasNext() == false at end");
            }
            assertEquals(1, cursor.closeCount(), "exhaustion closes vendor cursor once");
        }
        assertEquals(1, cursor.closeCount(), "extra close() after exhaustion is a no-op");
    }

    private static void testCursorSingleUse() {
        LegacyRecordCursor cursor = new LegacyRecordCursor(List.of(new LegacyRecord(1, "a")));
        try (CursorAdapter adapter = new CursorAdapter(cursor)) {
            adapter.iterator();
            assertThrows(IllegalStateException.class, adapter::iterator, "second iterator() must throw");
            assertThrows(IllegalStateException.class, adapter::stream, "stream() after iterator() must throw");
        }

        LegacyRecordCursor cursor2 = new LegacyRecordCursor(List.of(new LegacyRecord(1, "a")));
        try (CursorAdapter adapter2 = new CursorAdapter(cursor2);
             Stream<Entry> s = adapter2.stream()) {
            assertThrows(IllegalStateException.class, adapter2::stream, "second stream() must throw");
            assertThrows(IllegalStateException.class, adapter2::iterator, "iterator() after stream() must throw");
            assertEquals(1L, s.count(), "first stream still works");
        }
    }

    private static void testCursorCloseOnExhaustionAndIdempotency() {
        LegacyRecordCursor cursor = new LegacyRecordCursor(List.of(new LegacyRecord(1, "one")));
        CursorAdapter adapter = new CursorAdapter(cursor);
        List<Entry> items = new ArrayList<>();
        for (Entry e : adapter) {
            items.add(e);
        }
        assertEquals(1, items.size(), "for-each size");
        assertEquals(1, cursor.closeCount(), "closed on exhaustion");
        adapter.close();
        adapter.close();
        assertEquals(1, cursor.closeCount(), "close() may be called any number of times");
    }

    private static void testCursorStreamShortCircuitAndClose() {
        LegacyRecordCursor cursor = new LegacyRecordCursor(List.of(
                new LegacyRecord(1, "one"),
                new LegacyRecord(2, "two"),
                new LegacyRecord(3, "three"),
                new LegacyRecord(4, "four")
        ));
        CursorAdapter adapter = new CursorAdapter(cursor);
        List<Entry> firstTwo;
        try (Stream<Entry> stream = adapter.stream()) {
            firstTwo = stream.limit(2).toList();
        }
        assertEquals(List.of(new Entry("E-00001", "one"), new Entry("E-00002", "two")),
                firstTwo, "limit(2) result");
        assertEquals(2, cursor.fetchedCount(), "limit(2) must fetch no more than 2 records");
        assertEquals(1, cursor.closeCount(), "stream close must close vendor cursor once");
        adapter.close();
        assertEquals(1, cursor.closeCount(), "close count stays 1");
    }

    private static Throwable expectFutureFailure(CompletableFuture<?> future) {
        try {
            future.join();
            throw new AssertionError("Expected future to fail, but it succeeded");
        } catch (CompletionException e) {
            return e.getCause();
        }
    }

    private static void assertInstanceOf(Class<?> expected, Object actual, String message) {
        if (!expected.isInstance(actual)) {
            throw new AssertionError(message + " | expected " + expected.getSimpleName()
                    + " but got " + (actual == null ? "null" : actual.getClass().getName()),
                    actual instanceof Throwable t ? t : null);
        }
    }

    private static void assertNear(double expected, double actual, double eps, String message) {
        if (Math.abs(expected - actual) > eps) {
            throw new AssertionError(message + " | expected=" + expected + ", actual=" + actual);
        }
    }

    private static void assertEquals(Object expected, Object actual, String message) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError(message + " | expected=" + expected + ", actual=" + actual);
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
