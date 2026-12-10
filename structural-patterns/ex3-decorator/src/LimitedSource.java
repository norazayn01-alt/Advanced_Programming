import java.io.IOException;

/** Decorator enforcing a maximum byte limit and probing exactly one byte past the limit. */
public class LimitedSource extends FilterByteSource {
    private final long maxBytes;
    private long remaining;
    private boolean eof = false;

    public LimitedSource(ByteSource delegate, long maxBytes) {
        super(delegate);
        if (maxBytes < 0) {
            throw new IllegalArgumentException("maxBytes must be >= 0: " + maxBytes);
        }
        this.maxBytes = maxBytes;
        this.remaining = maxBytes;
    }

    @Override
    protected int doRead(byte[] buf, int off, int len) throws IOException {
        if (eof) {
            return -1;
        }
        if (remaining > 0) {
            int toRead = (int) Math.min(len, remaining);
            int n = delegate.read(buf, off, toRead);
            if (n == -1) {
                eof = true;
                return -1;
            }
            remaining -= n;
            return n;
        }
        byte[] probe = new byte[1];
        int n = delegate.read(probe, 0, 1);
        if (n == -1) {
            eof = true;
            return -1;
        }
        throw new PayloadTooLargeException("Stream exceeded limit of " + maxBytes + " bytes");
    }
}
