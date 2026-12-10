import java.io.Closeable;
import java.io.IOException;

public interface ByteSource extends Closeable {
    int read(byte[] buf, int off, int len) throws IOException;

    @Override
    void close() throws IOException;
}
