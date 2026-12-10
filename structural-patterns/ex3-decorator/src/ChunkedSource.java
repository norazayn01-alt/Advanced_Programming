import java.io.IOException;

/**
 * The CONCRETE COMPONENT used by the harness: serves an in-memory array, handing out at most {@code maxChunk} bytes
 * per call, and records how it is used. DO NOT MODIFY.
 */
public class ChunkedSource implements ByteSource {
    private final byte[] data;
    private final int maxChunk;
    private int pos;
    private boolean closed;
    private int closeCalls;
    private int readCalls;
    private boolean failOnClose;

    public ChunkedSource(byte[] data, int maxChunk) {
        this.data = data.clone();
        this.maxChunk = maxChunk;
    }

    public ChunkedSource failingOnClose() { this.failOnClose = true; return this; }

    public int closeCalls() { return closeCalls; }
    public int readCalls() { return readCalls; }
    public int bytesServed() { return pos; }

    @Override public int read(byte[] buf, int off, int len) throws IOException {
        if (buf == null) throw new NullPointerException("buf");
        if (off < 0 || len < 0 || off + len > buf.length) throw new IndexOutOfBoundsException();
        readCalls++;
        if (closed) throw new IOException("source closed");
        if (len == 0) return 0;
        if (pos >= data.length) return -1;
        int n = Math.min(Math.min(len, maxChunk), data.length - pos);
        System.arraycopy(data, pos, buf, off, n);
        pos += n;
        return n;
    }

    @Override public void close() throws IOException {
        closeCalls++;
        closed = true;
        if (failOnClose) throw new IOException("close failed");
    }
}
