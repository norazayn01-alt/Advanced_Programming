import java.io.IOException;
import java.util.zip.CRC32;

/**
 * Decorator verifying a trailing 4-byte big-endian CRC-32 checksum without exposing
 * the trailer bytes to callers.
 */
public class ChecksumSource extends FilterByteSource {
    private static final int TRAILER_SIZE = 4;

    private final byte[] tail = new byte[TRAILER_SIZE];
    private int tailLen = 0;
    private final CRC32 crc = new CRC32();
    private boolean eof = false;
    private boolean mismatch = false;

    public ChecksumSource(ByteSource delegate) {
        super(delegate);
    }

    @Override
    protected int doRead(byte[] buf, int off, int len) throws IOException {
        if (mismatch) {
            throw new ChecksumMismatchException("Checksum verification already failed");
        }
        if (eof) {
            return -1;
        }

        while (tailLen < TRAILER_SIZE) {
            int r = delegate.read(tail, tailLen, TRAILER_SIZE - tailLen);
            if (r == -1) {
                mismatch = true;
                throw new ChecksumMismatchException("Stream ended before 4-byte CRC-32 trailer (" + tailLen + " bytes)");
            }
            tailLen += r;
        }

        byte[] tmp = new byte[Math.min(len, 4096)];
        int n = delegate.read(tmp, 0, tmp.length);
        if (n == -1) {
            long expected = ((tail[0] & 0xFFL) << 24)
                    | ((tail[1] & 0xFFL) << 16)
                    | ((tail[2] & 0xFFL) << 8)
                    | (tail[3] & 0xFFL);
            if (expected != crc.getValue()) {
                mismatch = true;
                throw new ChecksumMismatchException(
                        String.format("CRC-32 mismatch: expected 0x%08x, computed 0x%08x", expected, crc.getValue()));
            }
            eof = true;
            return -1;
        }

        // Shift n newly read bytes through the 4-byte tail window, emitting n confirmed payload bytes.
        int emitFromTail = Math.min(TRAILER_SIZE, n);
        crc.update(tail, 0, emitFromTail);
        System.arraycopy(tail, 0, buf, off, emitFromTail);

        if (n >= TRAILER_SIZE) {
            int emitFromTmp = n - TRAILER_SIZE;
            if (emitFromTmp > 0) {
                crc.update(tmp, 0, emitFromTmp);
                System.arraycopy(tmp, 0, buf, off + emitFromTail, emitFromTmp);
            }
            System.arraycopy(tmp, emitFromTmp, tail, 0, TRAILER_SIZE);
        } else {
            int keep = TRAILER_SIZE - n;
            System.arraycopy(tail, n, tail, 0, keep);
            System.arraycopy(tmp, 0, tail, keep, n);
        }
        return n;
    }
}
