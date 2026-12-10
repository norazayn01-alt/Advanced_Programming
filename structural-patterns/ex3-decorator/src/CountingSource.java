import java.io.IOException;

/** Decorator counting total bytes delivered to callers. */
public class CountingSource extends FilterByteSource {
    private long bytesRead = 0L;
    private boolean eof = false;

    public CountingSource(ByteSource delegate) {
        super(delegate);
    }

    /** Total number of bytes delivered to callers of this decorator so far. */
    public long bytesRead() {
        return bytesRead;
    }

    @Override
    protected int doRead(byte[] buf, int off, int len) throws IOException {
        if (eof) {
            return -1;
        }
        int n = delegate.read(buf, off, len);
        if (n == -1) {
            eof = true;
            return -1;
        }
        bytesRead += n;
        return n;
    }
}
