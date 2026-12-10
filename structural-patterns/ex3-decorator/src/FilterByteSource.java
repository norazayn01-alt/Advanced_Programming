import java.io.IOException;
import java.util.Objects;
import java.util.Optional;

/**
 * Package-private base class centralizing the ByteSource contract:
 * argument validation, len == 0 fast path, idempotent close(), and read-after-close error.
 */
abstract class FilterByteSource implements ByteSource {
    protected final ByteSource delegate;
    private boolean closed = false;

    protected FilterByteSource(ByteSource delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate must not be null");
    }

    @Override
    public final int read(byte[] buf, int off, int len) throws IOException {
        if (buf == null) {
            throw new NullPointerException("buf must not be null");
        }
        if (off < 0 || len < 0 || off + len > buf.length) {
            throw new IndexOutOfBoundsException("Invalid slice: off=" + off + ", len=" + len + ", buf.length=" + buf.length);
        }
        if (closed) {
            throw new IOException("Stream is closed");
        }
        if (len == 0) {
            return 0;
        }
        return doRead(buf, off, len);
    }

    protected abstract int doRead(byte[] buf, int off, int len) throws IOException;

    @Override
    public final void close() throws IOException {
        if (!closed) {
            closed = true;
            delegate.close();
        }
    }

    ByteSource unwrap() {
        return delegate;
    }

    /**
     * Stretch: walks a decorator stack from top to bottom without exposing the delegate publicly.
     */
    public static <T> Optional<T> find(ByteSource top, Class<T> type) {
        Objects.requireNonNull(type, "type must not be null");
        ByteSource cur = top;
        while (cur != null) {
            if (type.isInstance(cur)) {
                return Optional.of(type.cast(cur));
            }
            cur = (cur instanceof FilterByteSource f) ? f.unwrap() : null;
        }
        return Optional.empty();
    }
}
