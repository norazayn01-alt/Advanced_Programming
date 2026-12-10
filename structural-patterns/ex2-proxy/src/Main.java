import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;

/** Self-checking harness. DO NOT MODIFY. */
public class Main {
    static int failures = 0;

    static byte[] b(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    public static void main(String[] args) {
        cachingProxy();
        lazyProxy();
        protectionProxy();
        dynamicProxy();
        System.out.println();
        System.out.println(failures == 0 ? "ALL CHECKS PASSED" : failures + " CHECK(S) FAILED");
        System.exit(failures == 0 ? 0 : 1);
    }

    // ================================================================================== Part A
    static void cachingProxy() {
        System.out.println("== Part A: CachingBlobStore ==");

        check("a second read of the same key is served from the cache", () -> {
            RemoteBlobStore r = new RemoteBlobStore(1);
            r.seed("a", b("hello"));
            CachingBlobStore c = new CachingBlobStore(r, 10, 1000);
            eqBytes(b("hello"), c.read("a"));
            eqBytes(b("hello"), c.read("a"));
            eq(1, r.readCalls());
        });
        check("callers can never corrupt the cache through arrays (in either direction)", () -> {
            RemoteBlobStore r = new RemoteBlobStore(1);
            r.seed("a", b("hello"));
            CachingBlobStore c = new CachingBlobStore(r, 10, 1000);
            byte[] first = c.read("a");
            first[0] = 'X';
            eqBytes(b("hello"), c.read("a"));
            byte[] src = b("abc");
            c.write("k", src);
            src[0] = 'Z';
            eqBytes(b("abc"), c.read("k"));
            eqBytes(b("abc"), r.peek("k"));
        });
        check("a missing blob is reported every time and is never cached", () -> {
            RemoteBlobStore r = new RemoteBlobStore(1);
            CachingBlobStore c = new CachingBlobStore(r, 10, 1000);
            expect(BlobNotFoundException.class, () -> c.read("missing"));
            expect(BlobNotFoundException.class, () -> c.read("missing"));
            eq(2, r.readCalls());
            require(!c.isCached("missing"), "absent key must not be cached");
        });
        check("write goes through to the subject and the new value is served from the cache", () -> {
            RemoteBlobStore r = new RemoteBlobStore(1);
            CachingBlobStore c = new CachingBlobStore(r, 10, 1000);
            c.write("k", b("v1"));
            eqBytes(b("v1"), r.peek("k"));
            eqBytes(b("v1"), c.read("k"));
            eq(0, r.readCalls());
            eq(1, r.writeCalls());
            c.write("k", b("v2"));
            eqBytes(b("v2"), c.read("k"));
            eq(0, r.readCalls());
        });
        check("a failed write evicts the key and propagates the failure", () -> {
            RemoteBlobStore r = new RemoteBlobStore(1);
            r.seed("k", b("old"));
            CachingBlobStore c = new CachingBlobStore(r, 10, 1000);
            c.read("k");
            r.failNextWrites(1);
            expect(StoreUnavailableException.class, () -> c.write("k", b("new")));
            require(!c.isCached("k"), "entry must be evicted after a failed write");
            eqBytes(b("old"), c.read("k"));
            eq(2, r.readCalls());
        });
        check("delete removes the key from subject and cache", () -> {
            RemoteBlobStore r = new RemoteBlobStore(1);
            r.seed("k", b("v"));
            CachingBlobStore c = new CachingBlobStore(r, 10, 1000);
            c.read("k");
            c.delete("k");
            require(!c.isCached("k"), "still cached after delete");
            expect(BlobNotFoundException.class, () -> c.read("k"));
            require(!c.exists("k"), "exists after delete");
            eq(1, r.deleteCalls());
        });
        check("exists is answered locally for cached keys, delegated (and not cached) otherwise", () -> {
            RemoteBlobStore r = new RemoteBlobStore(1);
            r.seed("k", b("v"));
            CachingBlobStore c = new CachingBlobStore(r, 10, 1000);
            c.read("k");
            require(c.exists("k"), "cached key exists");
            eq(0, r.existsCalls());
            require(!c.exists("nope"), "missing key");
            require(!c.exists("nope"), "missing key again");
            eq(2, r.existsCalls());
        });
        check("least-recently-used entry is evicted when the entry limit is exceeded", () -> {
            RemoteBlobStore r = new RemoteBlobStore(1);
            for (String k : List.of("a", "b", "c")) r.seed(k, b(k));
            CachingBlobStore c = new CachingBlobStore(r, 2, 1000);
            c.read("a");
            c.read("b");
            c.read("a");
            c.read("c");
            require(c.isCached("a") && c.isCached("c") && !c.isCached("b"), "wrong eviction victim");
            eq(2, c.cachedEntries());
        });
        check("the byte budget is enforced; oversized blobs are served but never cached", () -> {
            RemoteBlobStore r = new RemoteBlobStore(1);
            for (String k : List.of("a", "b", "c")) r.seed(k, b("1234"));
            r.seed("big", b("12345678901"));
            CachingBlobStore c = new CachingBlobStore(r, 10, 10);
            c.read("a");
            c.read("b");
            eq(8L, c.cachedBytes());
            c.read("c");
            eq(8L, c.cachedBytes());
            require(!c.isCached("a") && c.isCached("b") && c.isCached("c"), "wrong eviction victim");
            eqBytes(b("12345678901"), c.read("big"));
            require(!c.isCached("big"), "oversized blob cached");
            eq(8L, c.cachedBytes());
            require(c.isCached("b") && c.isCached("c"), "oversized blob must not evict others");
            c.write("b", b("12345678901"));
            require(!c.isCached("b"), "an oversized write must drop the stale entry");
            eq(4L, c.cachedBytes());
        });
        check("constructor arguments are validated", () -> {
            RemoteBlobStore r = new RemoteBlobStore(1);
            expect(IllegalArgumentException.class, () -> new CachingBlobStore(r, 0, 10));
            expect(IllegalArgumentException.class, () -> new CachingBlobStore(r, 1, 0));
            expect(NullPointerException.class, () -> new CachingBlobStore(null, 1, 10));
        });
        check("16 simultaneous reads of one uncached key cause exactly one subject read", () -> {
            RemoteBlobStore r = new RemoteBlobStore(100);
            r.seed("k", b("payload"));
            CachingBlobStore c = new CachingBlobStore(r, 10, 1000);
            for (Object o : parallel(16, i -> () -> c.read("k"))) eqBytes(b("payload"), (byte[]) o);
            eq(1, r.readCalls());
        });
        check("simultaneous readers share one failure; the failure is not cached", () -> {
            RemoteBlobStore r = new RemoteBlobStore(250);
            r.seed("k", b("payload"));
            r.failNextReads(1);
            CachingBlobStore c = new CachingBlobStore(r, 10, 1000);
            for (Object o : parallel(8, i -> () -> c.read("k"))) {
                require(o instanceof StoreUnavailableException, "expected a shared StoreUnavailableException, got " + describe(o));
            }
            eq(1, r.readCalls());
            eqBytes(b("payload"), c.read("k"));
            eq(2, r.readCalls());
        });
        check("reads of different keys do not wait for each other", () -> {
            RemoteBlobStore r = new RemoteBlobStore(150);
            for (int i = 0; i < 8; i++) r.seed("k" + i, b("v" + i));
            CachingBlobStore c = new CachingBlobStore(r, 20, 1000);
            long start = System.nanoTime();
            List<Object> results = parallel(8, i -> () -> c.read("k" + i));
            long ms = (System.nanoTime() - start) / 1_000_000;
            for (int i = 0; i < 8; i++) eqBytes(b("v" + i), (byte[]) results.get(i));
            require(ms < 700, "8 independent reads took " + ms + " ms");
        });
        check("a slow read that straddles a write cannot leave stale data in the cache", () -> {
            GatedStore g = new GatedStore();
            g.data.put("k", b("v1"));
            CachingBlobStore c = new CachingBlobStore(g, 10, 100);
            ExecutorService ex = Executors.newCachedThreadPool();
            try {
                Future<byte[]> slow = ex.submit(() -> c.read("k"));
                require(g.firstReadStarted.await(5, TimeUnit.SECONDS), "slow read never started");
                c.write("k", b("v2"));
                g.releaseFirstRead.countDown();
                slow.get(5, TimeUnit.SECONDS);
                eqBytes(b("v2"), c.read("k"));
            } finally {
                g.releaseFirstRead.countDown();
                ex.shutdownNow();
            }
        });
        check("a read that starts after a write never joins an older in-flight read", () -> {
            GatedStore g = new GatedStore();
            g.data.put("k", b("v1"));
            CachingBlobStore c = new CachingBlobStore(g, 10, 4);
            ExecutorService ex = Executors.newCachedThreadPool();
            try {
                Future<byte[]> slow = ex.submit(() -> c.read("k"));
                require(g.firstReadStarted.await(5, TimeUnit.SECONDS), "slow read never started");
                c.write("k", b("version-two"));
                Future<byte[]> fresh = ex.submit(() -> c.read("k"));
                byte[] got;
                try {
                    got = fresh.get(2, TimeUnit.SECONDS);
                } catch (TimeoutException e) {
                    throw new AssertionError("a read started after the write is stuck behind the older in-flight read");
                }
                eqBytes(b("version-two"), got);
                g.releaseFirstRead.countDown();
                slow.get(5, TimeUnit.SECONDS);
                require(!c.isCached("k"), "stale or oversized value was cached");
            } finally {
                g.releaseFirstRead.countDown();
                ex.shutdownNow();
            }
        });
    }

    // ================================================================================== Part B
    static void lazyProxy() {
        System.out.println("== Part B: LazyBlobStore ==");

        check("nothing is created until the first call, which creates the subject", () -> {
            AtomicInteger made = new AtomicInteger();
            RemoteBlobStore r = new RemoteBlobStore(1);
            LazyBlobStore l = new LazyBlobStore(() -> { made.incrementAndGet(); return r; });
            require(!l.isInitialized(), "initialised too early");
            eq(0, made.get());
            require(!l.exists("x"), "exists");
            require(l.isInitialized(), "must be initialised after use");
            l.exists("y");
            eq(1, made.get());
        });
        check("16 racing first calls create the subject exactly once", () -> {
            AtomicInteger made = new AtomicInteger();
            RemoteBlobStore r = new RemoteBlobStore(1);
            LazyBlobStore l = new LazyBlobStore(() -> { made.incrementAndGet(); sleep(100); return r; });
            parallel(16, i -> () -> l.exists("x"));
            eq(1, made.get());
            eq(16, r.existsCalls());
        });
        check("a failing factory is not remembered: the next call tries again", () -> {
            AtomicInteger made = new AtomicInteger();
            RemoteBlobStore r = new RemoteBlobStore(1);
            IllegalArgumentException boom = new IllegalArgumentException("boom");
            LazyBlobStore l = new LazyBlobStore(() -> {
                if (made.incrementAndGet() == 1) throw boom;
                return r;
            });
            try {
                l.exists("x");
                throw new AssertionError("expected the factory's exception");
            } catch (IllegalArgumentException e) {
                require(e == boom, "the factory's exception must propagate unchanged");
            }
            require(!l.isInitialized(), "must not be initialised after a failure");
            require(!l.exists("x"), "second attempt");
            eq(2, made.get());
        });
        check("a factory that returns null yields IllegalStateException", () -> {
            LazyBlobStore l = new LazyBlobStore(() -> null);
            expect(IllegalStateException.class, () -> l.exists("x"));
            require(!l.isInitialized(), "must not be initialised");
        });
        check("all four operations are delegated; the subject's exceptions pass through unchanged", () -> {
            RemoteBlobStore r = new RemoteBlobStore(1);
            LazyBlobStore l = new LazyBlobStore(() -> r);
            l.write("k", b("v"));
            eqBytes(b("v"), l.read("k"));
            require(l.exists("k"), "exists");
            l.delete("k");
            expect(BlobNotFoundException.class, () -> l.read("k"));
            eq(1, r.writeCalls());
            eq(2, r.readCalls());
            eq(1, r.existsCalls());
            eq(1, r.deleteCalls());
        });
        check("a null factory is rejected", () -> expect(NullPointerException.class, () -> new LazyBlobStore(null)));
    }

    // ================================================================================== Part C
    static void protectionProxy() {
        System.out.println("== Part C: AccessControlBlobStore ==");

        check("role/operation matrix: allowed calls pass through, denied calls never reach the subject", () -> {
            String[] ops = {"read", "exists", "write", "delete"};
            boolean[][] allowed = {
                {true, true, false, false},   // READER
                {true, true, true, false},    // WRITER
                {true, true, true, true}};    // ADMIN
            for (Role role : Role.values()) {
                for (int op = 0; op < ops.length; op++) {
                    RemoteBlobStore r = new RemoteBlobStore(1);
                    r.seed("k", b("v"));
                    Role[] holder = {role};
                    AccessControlBlobStore p = new AccessControlBlobStore(r, () -> holder[0], s -> { });
                    final int which = op;
                    Body call = () -> {
                        switch (which) {
                            case 0 -> p.read("k");
                            case 1 -> p.exists("k");
                            case 2 -> p.write("k", b("x"));
                            default -> p.delete("k");
                        }
                    };
                    int before = r.readCalls() + r.existsCalls() + r.writeCalls() + r.deleteCalls();
                    String label = role + " " + ops[op];
                    if (allowed[role.ordinal()][op]) {
                        call.run();
                        eq(before + 1, r.readCalls() + r.existsCalls() + r.writeCalls() + r.deleteCalls());
                    } else {
                        try {
                            call.run();
                            throw new AssertionError(label + " should be denied");
                        } catch (AccessDeniedException expected) { /* ok */ }
                        eq(before, r.readCalls() + r.existsCalls() + r.writeCalls() + r.deleteCalls());
                    }
                }
            }
        });
        check("every attempt is audited in the exact format, before the subject is called", () -> {
            RemoteBlobStore r = new RemoteBlobStore(1);
            r.seed("k", b("v"));
            List<String> audit = new ArrayList<>();
            Role[] holder = {Role.READER};
            AccessControlBlobStore p = new AccessControlBlobStore(r, () -> holder[0], audit::add);
            p.read("k");
            try { p.write("k", b("x")); } catch (AccessDeniedException expected) { /* ok */ }
            holder[0] = Role.ADMIN;
            p.delete("k");
            p.exists("z");
            eq(List.of("ALLOWED READER read k", "DENIED READER write k", "ALLOWED ADMIN delete k", "ALLOWED ADMIN exists z"), audit);
        });
        check("the role is looked up once per call, at call time", () -> {
            RemoteBlobStore r = new RemoteBlobStore(1);
            AtomicInteger lookups = new AtomicInteger();
            Role[] holder = {Role.READER};
            AccessControlBlobStore p = new AccessControlBlobStore(r, () -> { lookups.incrementAndGet(); return holder[0]; }, s -> { });
            p.exists("a");
            p.exists("b");
            holder[0] = Role.WRITER;
            p.write("a", b("1"));
            eq(3, lookups.get());
            holder[0] = Role.READER;
            expect(AccessDeniedException.class, () -> p.write("a", b("2")));
            eq(4, lookups.get());
        });
        check("no role at all is a denial", () -> {
            RemoteBlobStore r = new RemoteBlobStore(1);
            List<String> audit = new ArrayList<>();
            AccessControlBlobStore p = new AccessControlBlobStore(r, () -> null, audit::add);
            expect(AccessDeniedException.class, () -> p.read("k"));
            eq(List.of("DENIED null read k"), audit);
            eq(0, r.readCalls());
        });
        check("the subject's own exceptions pass through unchanged", () -> {
            RemoteBlobStore r = new RemoteBlobStore(1);
            AccessControlBlobStore p = new AccessControlBlobStore(r, () -> Role.ADMIN, s -> { });
            expect(BlobNotFoundException.class, () -> p.read("missing"));
        });
        check("constructor arguments must not be null", () -> {
            RemoteBlobStore r = new RemoteBlobStore(1);
            expect(NullPointerException.class, () -> new AccessControlBlobStore(null, () -> Role.ADMIN, s -> { }));
            expect(NullPointerException.class, () -> new AccessControlBlobStore(r, null, s -> { }));
            expect(NullPointerException.class, () -> new AccessControlBlobStore(r, () -> Role.ADMIN, null));
        });
    }

    // ================================================================================== Part D
    interface Greeter {
        String greet(String name) throws IOException;

        default String shout(String name) throws IOException { return greet(name).toUpperCase(); }
    }

    static class Fatal extends Error {
        Fatal(String m) { super(m); }
    }

    static class Flaky implements Greeter {
        final AtomicInteger calls = new AtomicInteger();
        final int failFirst;
        final Throwable failure;

        Flaky(int failFirst, Throwable failure) { this.failFirst = failFirst; this.failure = failure; }

        @Override public String greet(String name) throws IOException {
            if (calls.incrementAndGet() <= failFirst) {
                if (failure instanceof IOException e) throw e;
                if (failure instanceof RuntimeException e) throw e;
                if (failure instanceof Error e) throw e;
            }
            return "hello " + name;
        }
    }

    static void dynamicProxy() {
        System.out.println("== Part D: Proxies.withRetry ==");

        check("retries until the call succeeds", () -> {
            Flaky target = new Flaky(2, new IOException("flaky"));
            Greeter g = Proxies.withRetry(Greeter.class, target, 3, t -> t instanceof IOException);
            eq("hello bob", g.greet("bob"));
            eq(3, target.calls.get());
        });
        check("when attempts run out, the target's original checked exception arrives unwrapped", () -> {
            IOException failure = new IOException("always");
            Flaky target = new Flaky(100, failure);
            Greeter g = Proxies.withRetry(Greeter.class, target, 3, t -> t instanceof IOException);
            try {
                g.greet("bob");
                throw new AssertionError("expected an IOException");
            } catch (IOException e) {
                require(e == failure, "the original exception instance must be rethrown, got " + e);
            }
            eq(3, target.calls.get());
        });
        check("exceptions the predicate rejects are rethrown unchanged after a single attempt", () -> {
            IllegalArgumentException failure = new IllegalArgumentException("bad input");
            Flaky target = new Flaky(100, failure);
            Greeter g = Proxies.withRetry(Greeter.class, target, 5, t -> t instanceof IOException);
            try {
                g.greet("bob");
                throw new AssertionError("expected an IllegalArgumentException");
            } catch (IllegalArgumentException e) {
                require(e == failure, "wrong exception: " + e);
            }
            eq(1, target.calls.get());
        });
        check("an Error is never retried, whatever the predicate says", () -> {
            Fatal failure = new Fatal("fatal");
            Flaky target = new Flaky(100, failure);
            Greeter g = Proxies.withRetry(Greeter.class, target, 5, t -> true);
            try {
                g.greet("bob");
                throw new AssertionError("expected a Fatal error");
            } catch (Fatal e) {
                require(e == failure, "wrong error: " + e);
            }
            eq(1, target.calls.get());
        });
        check("default interface methods are proxied too, and retried as a whole", () -> {
            Flaky target = new Flaky(1, new IOException("flaky"));
            Greeter g = Proxies.withRetry(Greeter.class, target, 3, t -> t instanceof IOException);
            eq("HELLO AMY", g.shout("amy"));
            eq(2, target.calls.get());
        });
        check("equals, hashCode and toString are answered by the proxy and never reach the target", () -> {
            Flaky target = new Flaky(0, new IOException());
            Greeter g = Proxies.withRetry(Greeter.class, target, 3, t -> true);
            eq("Retrying[" + target + "]", g.toString());
            require(g.equals(g), "equals(self)");
            require(!g.equals(target), "equals(target)");
            eq(System.identityHashCode(g), g.hashCode());
            eq(0, target.calls.get());
        });
        check("the result is a java.lang.reflect.Proxy that implements the interface", () -> {
            Greeter g = Proxies.withRetry(Greeter.class, new Flaky(0, new IOException()), 2, t -> true);
            require(g instanceof Greeter && Proxy.isProxyClass(g.getClass()), "not a dynamic proxy");
        });
        check("works for any interface: BlobStore with injected outages", () -> {
            RemoteBlobStore r = new RemoteBlobStore(1);
            r.seed("k", b("v"));
            r.failNextReads(2);
            BlobStore p = Proxies.withRetry(BlobStore.class, r, 3, t -> t instanceof StoreUnavailableException);
            eqBytes(b("v"), p.read("k"));
            eq(3, r.readCalls());
            expect(BlobNotFoundException.class, () -> p.read("missing"));
            eq(4, r.readCalls());
        });
        check("arguments are validated", () -> {
            Flaky target = new Flaky(0, new IOException());
            expect(IllegalArgumentException.class, () -> Proxies.withRetry(Greeter.class, target, 0, t -> true));
            expect(IllegalArgumentException.class, () -> Proxies.<String>withRetry(String.class, "x", 2, t -> true));
            expect(NullPointerException.class, () -> Proxies.withRetry(Greeter.class, null, 2, t -> true));
            expect(NullPointerException.class, () -> Proxies.withRetry(Greeter.class, target, 2, null));
            expect(NullPointerException.class, () -> Proxies.withRetry(null, target, 2, t -> true));
        });
    }

    // ------------------------------------------------------------------------------------------
    /** A subject whose FIRST read pauses (after capturing the value it will return) until released. */
    static class GatedStore implements BlobStore {
        final Map<String, byte[]> data = new ConcurrentHashMap<>();
        final CountDownLatch firstReadStarted = new CountDownLatch(1);
        final CountDownLatch releaseFirstRead = new CountDownLatch(1);
        final AtomicInteger readCalls = new AtomicInteger();

        @Override public byte[] read(String key) throws StoreException {
            byte[] v = data.get(key);
            if (v == null) throw new BlobNotFoundException(key);
            if (readCalls.getAndIncrement() == 0) {
                firstReadStarted.countDown();
                try { releaseFirstRead.await(10, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
            return v.clone();
        }
        @Override public void write(String key, byte[] value) { data.put(key, value.clone()); }
        @Override public void delete(String key) { data.remove(key); }
        @Override public boolean exists(String key) { return data.containsKey(key); }
    }

    interface Body { void run() throws Throwable; }

    static void check(String label, Body body) {
        try {
            body.run();
            System.out.println("  PASS  " + label);
        } catch (Throwable t) {
            failures++;
            Throwable root = t;
            while (root.getCause() != null && !(root instanceof AssertionError)) root = root.getCause();
            System.out.println("  FAIL  " + label);
            System.out.println("          -> " + root.getClass().getSimpleName() + ": " + root.getMessage());
        }
    }

    /** Runs n copies of a task released simultaneously; results are the return value or the thrown Throwable. */
    static <T> List<Object> parallel(int n, IntFunction<Callable<T>> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CyclicBarrier gate = new CyclicBarrier(n);
        try {
            List<Future<T>> fs = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                Callable<T> c = task.apply(i);
                fs.add(pool.submit(() -> { gate.await(); return c.call(); }));
            }
            List<Object> out = new ArrayList<>();
            for (Future<T> f : fs) {
                try { out.add(f.get(30, TimeUnit.SECONDS)); } catch (ExecutionException e) { out.add(e.getCause()); }
            }
            return out;
        } finally {
            pool.shutdownNow();
        }
    }

    static void expect(Class<? extends Throwable> type, Body body) throws Throwable {
        try {
            body.run();
        } catch (Throwable t) {
            if (type.isInstance(t)) return;
            throw new AssertionError("expected " + type.getSimpleName() + " but got " + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
        throw new AssertionError("expected " + type.getSimpleName() + " but nothing was thrown");
    }

    static String describe(Object o) { return o instanceof Throwable t ? t.getClass().getSimpleName() : String.valueOf(o); }

    static void eq(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("expected " + expected + " but was " + actual);
    }

    static void eqBytes(byte[] expected, byte[] actual) {
        if (!Arrays.equals(expected, actual)) {
            throw new AssertionError("expected '" + new String(expected, StandardCharsets.UTF_8) + "' but was '"
                + (actual == null ? "null" : new String(actual, StandardCharsets.UTF_8)) + "'");
        }
    }

    static void require(boolean c, String m) { if (!c) throw new AssertionError(m); }

    static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
