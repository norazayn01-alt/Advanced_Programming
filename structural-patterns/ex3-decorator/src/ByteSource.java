import java.io.Closeable;
import java.io.IOException;

/**
 * The COMPONENT interface: a pull-based stream of bytes with the same contract as java.io.InputStream. DO NOT MODIFY.
 *
 * read(buf, off, len):
 *   - Reads up to len bytes into buf starting at off.
 *   - Returns the number of bytes read (always at least 1 when len > 0: it must not return 0 for a positive len),
 *     or -1 if the end of the data has been reached. Returns 0 only when len == 0.
 *   - Throws NullPointerException if buf is null, and IndexOutOfBoundsException if off or len is negative or
 *     off + len exceeds buf.length.
 *   - Throws IOException if the source has been closed.
 * close(): releases the source; may be called any number of times.
 */
public interface ByteSource extends Closeable {
    int read(byte[] buf, int off, int len) throws IOException;

    @Override
    void close() throws IOException;
}
