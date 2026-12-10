import java.util.Objects;
import java.util.function.Supplier;

/** PART B - a virtual proxy that lazily creates the subject on first operation. */
public class LazyBlobStore implements BlobStore {
    private final Supplier<? extends BlobStore> factory;
    private volatile BlobStore subject;
    private final Object initLock = new Object();

    public LazyBlobStore(Supplier<? extends BlobStore> factory) {
        this.factory = Objects.requireNonNull(factory, "factory must not be null");
    }

    public boolean isInitialized() {
        return subject != null;
    }

    private BlobStore subject() {
        BlobStore s = subject;
        if (s != null) {
            return s;
        }
        synchronized (initLock) {
            s = subject;
            if (s != null) {
                return s;
            }
            BlobStore created = factory.get();
            if (created == null) {
                throw new IllegalStateException("BlobStore factory returned null");
            }
            subject = created;
            return created;
        }
    }

    @Override
    public byte[] read(String key) throws StoreException {
        return subject().read(key);
    }

    @Override
    public void write(String key, byte[] data) throws StoreException {
        subject().write(key, data);
    }

    @Override
    public void delete(String key) throws StoreException {
        subject().delete(key);
    }

    @Override
    public boolean exists(String key) throws StoreException {
        return subject().exists(key);
    }
}
