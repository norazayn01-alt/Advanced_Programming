import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A slow, countable, fault-injectable stand-in for a remote blob store: the REAL SUBJECT used by the harness.
 * Every operation costs {@code latencyMillis}. Stores and returns defensive copies. DO NOT MODIFY.
 */
public class RemoteBlobStore implements BlobStore {
    private final Map<String, byte[]> data = new ConcurrentHashMap<>();
    private final long latencyMillis;
    private final AtomicInteger reads = new AtomicInteger();
    private final AtomicInteger writes = new AtomicInteger();
    private final AtomicInteger deletes = new AtomicInteger();
    private final AtomicInteger existsCalls = new AtomicInteger();
    private final AtomicInteger failReads = new AtomicInteger();
    private final AtomicInteger failWrites = new AtomicInteger();

    public RemoteBlobStore(long latencyMillis) { this.latencyMillis = latencyMillis; }

    /** Puts data in directly: no latency, no counters. */
    public void seed(String key, byte[] value) { data.put(key, value.clone()); }

    /** Looks at the stored bytes directly: no latency, no counters. Null if absent. */
    public byte[] peek(String key) {
        byte[] v = data.get(key);
        return v == null ? null : v.clone();
    }

    public int readCalls() { return reads.get(); }
    public int writeCalls() { return writes.get(); }
    public int deleteCalls() { return deletes.get(); }
    public int existsCalls() { return existsCalls.get(); }

    public void failNextReads(int n) { failReads.set(n); }
    public void failNextWrites(int n) { failWrites.set(n); }

    @Override public byte[] read(String key) throws StoreException {
        reads.incrementAndGet();
        pause();
        if (failReads.getAndUpdate(n -> Math.max(0, n - 1)) > 0) throw new StoreUnavailableException("read failed");
        byte[] v = data.get(key);
        if (v == null) throw new BlobNotFoundException(key);
        return v.clone();
    }

    @Override public void write(String key, byte[] value) throws StoreException {
        writes.incrementAndGet();
        pause();
        if (failWrites.getAndUpdate(n -> Math.max(0, n - 1)) > 0) throw new StoreUnavailableException("write failed");
        data.put(key, value.clone());
    }

    @Override public void delete(String key) throws StoreException {
        deletes.incrementAndGet();
        pause();
        data.remove(key);
    }

    @Override public boolean exists(String key) throws StoreException {
        existsCalls.incrementAndGet();
        pause();
        return data.containsKey(key);
    }

    private void pause() {
        try { Thread.sleep(latencyMillis); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
