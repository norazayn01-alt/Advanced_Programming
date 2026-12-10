import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

/** PART A - a thread-safe LRU + byte-budget caching proxy with single-flight coalescing and write-epoch fencing. */
public class CachingBlobStore implements BlobStore {
    private final BlobStore subject;
    private final int maxEntries;
    private final long maxBytes;
    private final Duration ttl;
    private final Clock clock;

    private final Object lock = new Object();
    private final LinkedHashMap<String, CacheEntry> cache = new LinkedHashMap<>(16, 0.75f, true);
    private final Map<String, Long> keyEpochs = new HashMap<>();
    private final Map<String, InFlightRead> inFlightReads = new HashMap<>();
    private long currentBytes = 0L;

    private record CacheEntry(byte[] data, long expiresAtMillis) {
        boolean isExpired(Clock clock, Duration ttl) {
            return ttl != null && clock.millis() >= expiresAtMillis;
        }
    }

    private record InFlightRead(long epoch, CompletableFuture<byte[]> future) {
    }

    public CachingBlobStore(BlobStore subject, int maxEntries, long maxBytes) {
        this(subject, maxEntries, maxBytes, null, null);
    }

    /** Stretch constructor with optional TTL expiry using an injected Clock. */
    public CachingBlobStore(BlobStore subject, int maxEntries, long maxBytes, Duration ttl, Clock clock) {
        this.subject = Objects.requireNonNull(subject, "subject must not be null");
        if (maxEntries < 1) {
            throw new IllegalArgumentException("maxEntries must be >= 1");
        }
        if (maxBytes < 1) {
            throw new IllegalArgumentException("maxBytes must be >= 1");
        }
        if ((ttl == null) != (clock == null)) {
            throw new IllegalArgumentException("ttl and clock must both be null or both non-null");
        }
        if (ttl != null && (ttl.isZero() || ttl.isNegative())) {
            throw new IllegalArgumentException("ttl must be positive");
        }
        this.maxEntries = maxEntries;
        this.maxBytes = maxBytes;
        this.ttl = ttl;
        this.clock = clock;
    }

    public int cachedEntries() {
        synchronized (lock) {
            purgeExpired();
            return cache.size();
        }
    }

    public long cachedBytes() {
        synchronized (lock) {
            purgeExpired();
            return currentBytes;
        }
    }

    public boolean isCached(String key) {
        Objects.requireNonNull(key, "key must not be null");
        synchronized (lock) {
            CacheEntry entry = getLiveEntryNoAccessUpdate(key);
            return entry != null;
        }
    }

    @Override
    public byte[] read(String key) throws StoreException {
        Objects.requireNonNull(key, "key must not be null");

        InFlightRead leaderFlight = null;
        InFlightRead waiterFlight = null;
        long readEpoch;

        synchronized (lock) {
            CacheEntry hit = getLiveEntryWithAccessUpdate(key);
            if (hit != null) {
                return hit.data().clone();
            }

            readEpoch = keyEpochs.getOrDefault(key, 0L);
            InFlightRead existing = inFlightReads.get(key);
            if (existing != null && existing.epoch() == readEpoch) {
                waiterFlight = existing;
            } else {
                leaderFlight = new InFlightRead(readEpoch, new CompletableFuture<>());
                inFlightReads.put(key, leaderFlight);
            }
        }

        if (waiterFlight != null) {
            return awaitInFlight(waiterFlight.future()).clone();
        }

        try {
            byte[] raw = subject.read(key);
            byte[] stored = raw.clone();
            long expiresAt = ttl == null ? Long.MAX_VALUE : clock.millis() + ttl.toMillis();

            synchronized (lock) {
                inFlightReads.remove(key, leaderFlight);
                if (keyEpochs.getOrDefault(key, 0L) == readEpoch) {
                    putEntryLocked(key, new CacheEntry(stored, expiresAt));
                }
            }
            leaderFlight.future().complete(stored);
            return stored.clone();
        } catch (Throwable t) {
            synchronized (lock) {
                inFlightReads.remove(key, leaderFlight);
            }
            leaderFlight.future().completeExceptionally(t);
            throw rethrowAsStoreOrUnchecked(t);
        }
    }

    @Override
    public void write(String key, byte[] data) throws StoreException {
        Objects.requireNonNull(key, "key must not be null");
        Objects.requireNonNull(data, "data must not be null");
        byte[] callerCopy = data.clone();

        synchronized (lock) {
            bumpEpochAndDetachInFlight(key);
        }

        try {
            subject.write(key, callerCopy.clone());
        } catch (Throwable t) {
            synchronized (lock) {
                removeEntryLocked(key);
                bumpEpochAndDetachInFlight(key);
            }
            throw rethrowAsStoreOrUnchecked(t);
        }

        long expiresAt = ttl == null ? Long.MAX_VALUE : clock.millis() + ttl.toMillis();
        synchronized (lock) {
            putEntryLocked(key, new CacheEntry(callerCopy, expiresAt));
        }
    }

    @Override
    public void delete(String key) throws StoreException {
        Objects.requireNonNull(key, "key must not be null");
        synchronized (lock) {
            removeEntryLocked(key);
            bumpEpochAndDetachInFlight(key);
        }
        try {
            subject.delete(key);
        } finally {
            synchronized (lock) {
                removeEntryLocked(key);
                bumpEpochAndDetachInFlight(key);
            }
        }
    }

    @Override
    public boolean exists(String key) throws StoreException {
        Objects.requireNonNull(key, "key must not be null");
        synchronized (lock) {
            if (getLiveEntryNoAccessUpdate(key) != null) {
                return true;
            }
        }
        return subject.exists(key);
    }

    private void bumpEpochAndDetachInFlight(String key) {
        keyEpochs.merge(key, 1L, Long::sum);
        inFlightReads.remove(key);
    }

    private CacheEntry getLiveEntryWithAccessUpdate(String key) {
        CacheEntry entry = cache.get(key);
        if (entry == null) {
            return null;
        }
        if (entry.isExpired(clock, ttl)) {
            removeEntryLocked(key);
            return null;
        }
        return entry;
    }

    private CacheEntry getLiveEntryNoAccessUpdate(String key) {
        if (!cache.containsKey(key)) {
            return null;
        }
        // Scan-free peek via checking expiration; if expired, remove it
        for (Map.Entry<String, CacheEntry> e : cache.entrySet()) {
            if (e.getKey().equals(key)) {
                CacheEntry val = e.getValue();
                if (val.isExpired(clock, ttl)) {
                    removeEntryLocked(key);
                    return null;
                }
                return val;
            }
        }
        return null;
    }

    private void purgeExpired() {
        if (ttl == null) {
            return;
        }
        Iterator<Map.Entry<String, CacheEntry>> it = cache.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, CacheEntry> e = it.next();
            if (e.getValue().isExpired(clock, ttl)) {
                currentBytes -= e.getValue().data().length;
                it.remove();
            }
        }
    }

    private void putEntryLocked(String key, CacheEntry entry) {
        if (entry.data().length > maxBytes) {
            removeEntryLocked(key);
            return;
        }
        removeEntryLocked(key);
        cache.put(key, entry);
        currentBytes += entry.data().length;
        evictIfNeeded();
    }

    private void removeEntryLocked(String key) {
        CacheEntry prev = cache.remove(key);
        if (prev != null) {
            currentBytes -= prev.data().length;
        }
    }

    private void evictIfNeeded() {
        purgeExpired();
        Iterator<Map.Entry<String, CacheEntry>> it = cache.entrySet().iterator();
        while ((cache.size() > maxEntries || currentBytes > maxBytes) && it.hasNext()) {
            Map.Entry<String, CacheEntry> eldest = it.next();
            currentBytes -= eldest.getValue().data().length;
            it.remove();
        }
    }

    private static byte[] awaitInFlight(CompletableFuture<byte[]> future) throws StoreException {
        try {
            return future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new StoreUnavailableException("Interrupted while waiting for blob read");
        } catch (ExecutionException e) {
            throw rethrowAsStoreOrUnchecked(e.getCause());
        }
    }

    private static RuntimeException rethrowAsStoreOrUnchecked(Throwable t) throws StoreException {
        if (t instanceof StoreException se) {
            throw se;
        }
        if (t instanceof RuntimeException re) {
            throw re;
        }
        if (t instanceof Error err) {
            throw err;
        }
        throw new RuntimeException(t);
    }
}
