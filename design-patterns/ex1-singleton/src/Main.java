import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.lang.reflect.Constructor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.function.Supplier;

// DO NOT MODIFY - self-checking test harness
public class Main {
    public static void main(String[] args) throws Exception {
        testCounterStore();
        auditVariant(DclMetricsRegistry.class, DclMetricsRegistry::getInstance);
        auditVariant(HolderMetricsRegistry.class, HolderMetricsRegistry::getInstance);
        auditVariant(EnumMetricsRegistry.class, EnumMetricsRegistry::getInstance);
        testCheckoutService();
        testStretchReset();
        System.out.println("ex1-singleton: ALL CHECKS PASSED");
    }

    private static void testCounterStore() throws Exception {
        CounterStore store = new CounterStore();
        assertEquals(0L, store.get("missing"), "unknown counter should read 0");

        int threads = 8;
        int incrementsPerThread = 10_000;
        CyclicBarrier barrier = new CyclicBarrier(threads);
        List<Thread> workers = new ArrayList<>();
        List<Throwable> errors = Collections.synchronizedList(new ArrayList<>());

        for (int t = 0; t < threads; t++) {
            final int id = t;
            Thread worker = new Thread(() -> {
                try {
                    barrier.await();
                    for (int i = 0; i < incrementsPerThread; i++) {
                        store.increment("hot-key");
                        store.increment("key-" + id);
                    }
                } catch (Throwable e) {
                    errors.add(e);
                }
            });
            workers.add(worker);
            worker.start();
        }
        for (Thread worker : workers) {
            worker.join();
        }
        if (!errors.isEmpty()) {
            throw new AssertionError("CounterStore worker failed", errors.get(0));
        }

        assertEquals((long) threads * incrementsPerThread, store.get("hot-key"), "lost updates on shared key");
        for (int t = 0; t < threads; t++) {
            assertEquals((long) incrementsPerThread, store.get("key-" + t), "wrong count on independent key");
        }
    }

    private static <T extends MetricsRegistry> void auditVariant(Class<T> type, Supplier<T> supplier) throws Exception {
        assertEquals(0, ExpensiveInit.count(type), type.getSimpleName() + " must be initialized lazily");

        int threads = 64;
        CyclicBarrier barrier = new CyclicBarrier(threads);
        List<T> observed = Collections.synchronizedList(new ArrayList<>());
        List<Throwable> errors = Collections.synchronizedList(new ArrayList<>());
        List<Thread> workers = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            Thread worker = new Thread(() -> {
                try {
                    barrier.await();
                    observed.add(supplier.get());
                } catch (Throwable e) {
                    errors.add(e);
                }
            });
            workers.add(worker);
            worker.start();
        }
        for (Thread worker : workers) {
            worker.join();
        }
        if (!errors.isEmpty()) {
            throw new AssertionError(type.getSimpleName() + " concurrent getInstance failed", errors.get(0));
        }

        assertEquals(threads, observed.size(), "all 64 threads must observe an instance");
        T first = observed.get(0);
        for (T inst : observed) {
            if (inst != first) {
                throw new AssertionError(type.getSimpleName() + ": expected same instance across 64 threads");
            }
        }
        assertEquals(1, ExpensiveInit.count(type), type.getSimpleName() + " init must run once");

        // Serialization attack
        T deserialized = roundTripSerialize(first);
        if (deserialized != first) {
            throw new AssertionError(type.getSimpleName() + ": deserialization created a second instance");
        }

        // Reflection attack
        boolean reflectionBlocked = false;
        try {
            Constructor<?>[] ctors = type.getDeclaredConstructors();
            for (Constructor<?> ctor : ctors) {
                ctor.setAccessible(true);
                if (type.isEnum()) {
                    ctor.newInstance("ATTACK", 1);
                } else {
                    ctor.newInstance();
                }
            }
        } catch (Exception expected) {
            reflectionBlocked = true;
        }
        if (!reflectionBlocked) {
            throw new AssertionError(type.getSimpleName() + ": reflection created a new instance");
        }

        assertEquals(1, ExpensiveInit.count(type), type.getSimpleName() + " init count must stay 1 after attacks");

        first.increment("requests");
        first.increment("requests");
        assertEquals(2L, first.get("requests"), type.getSimpleName() + " counter mismatch");
    }

    @SuppressWarnings("unchecked")
    private static <T> T roundTripSerialize(T obj) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ObjectOutputStream oos = new ObjectOutputStream(baos)) {
            oos.writeObject(obj);
        }
        try (ObjectInputStream ois = new ObjectInputStream(new ByteArrayInputStream(baos.toByteArray()))) {
            return (T) ois.readObject();
        }
    }

    private static void testCheckoutService() throws Exception {
        ConcurrentHashMap<String, Long> fakeCounts = new ConcurrentHashMap<>();
        MetricsRegistry fakeRegistry = new MetricsRegistry() {
            @Override
            public void increment(String name) {
                fakeCounts.merge(name, 1L, Long::sum);
            }

            @Override
            public long get(String name) {
                return fakeCounts.getOrDefault(name, 0L);
            }
        };

        CheckoutService service = new CheckoutService(fakeRegistry);
        service.complete("ORD-1");
        service.complete("ORD-2");
        assertEquals(2L, fakeRegistry.get("checkout.completed"), "CheckoutService must report checkout.completed");

        Path checkoutSource = Path.of("src", "CheckoutService.java");
        if (Files.exists(checkoutSource)) {
            String src = Files.readString(checkoutSource);
            if (src.contains("DclMetricsRegistry")
                    || src.contains("HolderMetricsRegistry")
                    || src.contains("EnumMetricsRegistry")
                    || src.contains("getInstance")) {
                throw new AssertionError("CheckoutService must not reference any concrete registry or getInstance()");
            }
        }
    }

    private static void testStretchReset() {
        DclMetricsRegistry before = DclMetricsRegistry.getInstance();
        DclMetricsRegistry.resetForTesting();
        DclMetricsRegistry after = DclMetricsRegistry.getInstance();
        if (before == after) {
            throw new AssertionError("resetForTesting() should allow creating a fresh DclMetricsRegistry instance");
        }
        assertEquals(2, ExpensiveInit.count(DclMetricsRegistry.class), "expected 2 initializations after resetForTesting");
    }

    private static void assertEquals(long expected, long actual, String message) {
        if (expected != actual) {
            throw new AssertionError(message + " | expected=" + expected + ", actual=" + actual);
        }
    }
}
