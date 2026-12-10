import java.io.IOException;

/** Decorator decoding ASCII hexadecimal text (ignoring ASCII whitespace) into raw bytes. */
public class HexDecodingSource extends FilterByteSource {
    private final byte[] rawBuf = new byte[256];
    private int rawPos = 0;
    private int rawLen = 0;
    private int highNibble = -1;
    private boolean eof = false;

    public HexDecodingSource(ByteSource delegate) {
        super(delegate);
    }

    @Override
    protected int doRead(byte[] buf, int off, int len) throws IOException {
        if (eof) {
            return -1;
        }
        int written = 0;

        while (written < len) {
            if (rawPos >= rawLen) {
                // Deliver already-decoded bytes before touching delegate again
                if (written > 0) {
                    return written;
                }
                rawPos = 0;
                rawLen = delegate.read(rawBuf, 0, rawBuf.length);
                if (rawLen == -1) {
                    rawLen = 0;
                    if (highNibble != -1) {
                        throw new MalformedHexException("Odd number of hex digits at end of stream");
                    }
                    eof = true;
                    return -1;
                }
            }

            while (rawPos < rawLen && written < len) {
                int b = rawBuf[rawPos++] & 0xFF;
                if (isAsciiWhitespace(b)) {
                    continue;
                }
                int nibble = hexValue(b);
                if (nibble < 0) {
                    throw new MalformedHexException("Invalid hex byte: 0x" + Integer.toHexString(b));
                }
                if (highNibble < 0) {
                    highNibble = nibble;
                } else {
                    buf[off + written++] = (byte) ((highNibble << 4) | nibble);
                    highNibble = -1;
                }
            }
        }
        return written;
    }

    private static boolean isAsciiWhitespace(int b) {
        return b == ' ' || b == '\n' || b == '\r' || b == '\t';
    }

    private static int hexValue(int b) {
        if (b >= '0' && b <= '9') {
            return b - '0';
        }
        if (b >= 'a' && b <= 'f') {
            return 10 + (b - 'a');
        }
        if (b >= 'A' && b <= 'F') {
            return 10 + (b - 'A');
        }
        return -1;
    }
}
