import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.function.Function;
import java.util.zip.CRC32;

/** Self-checking harness. DO NOT MODIFY. */
public class Main {
    static int failures = 0;

    static byte[] ascii(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    static byte[] bytes(int... v) {
        byte[] out = new byte[v.length];
        for (int i = 0; i < v.length; i++) out[i] = (byte) v[i];
        return out;
    }

    static byte[] withCrc(byte[] payload) {
        CRC32 crc = new CRC32();
        crc.update(payload);
        long v = crc.getValue();
        byte[] out = Arrays.copyOf(payload, payload.length + 4);
        for (int i = 0; i < 4; i++) out[payload.length + i] = (byte) (v >>> (24 - 8 * i));
        return out;
    }

    /** Hex text with alternating letter case and a newline every {@code lineWidth} characters (0 = none). */
    static byte[] hex(byte[] data, int lineWidth) {
        StringBuilder sb = new StringBuilder();
        int chars = 0;
        for (int i = 0; i < data.length; i++) {
            String h = String.format("%02x", data[i] & 0xFF);
            if (i % 2 == 1) h = h.toUpperCase();
            for (char c : h.toCharArray()) {
                sb.append(c);
                if (lineWidth > 0 && ++chars % lineWidth == 0) sb.append('\n');
            }
        }
        return ascii(sb.toString());
    }

    static byte[] random(int n, long seed) {
        byte[] b = new byte[n];
        new Random(seed).nextBytes(b);
        return b;
    }

    record Drained(byte[] data, IOException error) {}

    /** Reads until EOF or failure, validating the read() contract on every call. */
    static Drained drain(ByteSource s, int bufSize) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[bufSize + 6];
        while (true) {
            Arrays.fill(buf, (byte) 0x7F);
            int n;
            try {
                n = s.read(buf, 3, bufSize);
            } catch (IOException e) {
                return new Drained(out.toByteArray(), e);
            }
            if (n == -1) return new Drained(out.toByteArray(), null);
            if (n < 1 || n > bufSize) throw new AssertionError("read(len=" + bufSize + ") returned " + n);
            for (int i = 0; i < 3; i++) if (buf[i] != 0x7F) throw new AssertionError("wrote before the offset");
            for (int i = 3 + bufSize; i < buf.length; i++) if (buf[i] != 0x7F) throw new AssertionError("wrote past off+len");
            out.write(buf, 3, n);
        }
    }

    static byte[] readAll(ByteSource s, int bufSize) {
        Drained d = drain(s, bufSize);
        if (d.error() != null) throw new AssertionError("unexpected " + d.error());
        return d.data();
    }

    public static void main(String[] args) throws Exception {
        System.out.println("== CountingSource ==");
        check("counts exactly the bytes it delivers, over partial reads", () -> {
            byte[] payload = random(100, 1);
            ChunkedSource src = new ChunkedSource(payload, 7);
            CountingSource c = new CountingSource(src);
            eqBytes(payload, readAll(c, 10));
            eq(100L, c.bytesRead());
            eq(-1, c.read(new byte[4], 0, 4));
            eq(100L, c.bytesRead());
        });
        check("a zero-length read returns 0, counts nothing and does not touch the delegate", () -> {
            ChunkedSource src = new ChunkedSource(bytes(1, 2, 3), 2);
            CountingSource c = new CountingSource(src);
            eq(0, c.read(new byte[4], 0, 0));
            eq(0L, c.bytesRead());
            eq(0, src.readCalls());
        });
        check("a single partial read is counted by what it returned", () -> {
            CountingSource c = new CountingSource(new ChunkedSource(random(50, 2), 4));
            int n = c.read(new byte[10], 0, 10);
            eq(4, n);
            eq(4L, c.bytesRead());
        });

        System.out.println("== LimitedSource ==");
        check("a payload under the limit passes through", () ->
            eqBytes(random(10, 3), readAll(new LimitedSource(new ChunkedSource(random(10, 3), 3), 20), 4)));
        check("a payload exactly at the limit passes through and ends cleanly", () -> {
            for (int buf : new int[] {1, 4, 10, 64}) {
                with("buf=" + buf, () -> eqBytes(random(10, 4), readAll(new LimitedSource(new ChunkedSource(random(10, 4), 3), 10), buf)));
            }
        });
        check("a payload over the limit: exactly `limit` bytes are delivered, then PayloadTooLargeException", () -> {
            byte[] payload = random(10, 5);
            for (int buf : new int[] {1, 3, 5, 64}) {
                with("buf=" + buf, () -> {
                    Drained d = drain(new LimitedSource(new ChunkedSource(payload, 4), 5), buf);
                    require(d.error() instanceof PayloadTooLargeException, "error was " + d.error());
                    eqBytes(Arrays.copyOf(payload, 5), d.data());
                });
            }
        });
        check("limit 0: an empty source is fine, a non-empty one is too large", () -> {
            eq(0, readAll(new LimitedSource(new ChunkedSource(new byte[0], 4), 0), 8).length);
            Drained d = drain(new LimitedSource(new ChunkedSource(bytes(9), 4), 0), 8);
            require(d.error() instanceof PayloadTooLargeException, "error was " + d.error());
            eq(0, d.data().length);
        });
        check("detecting excess consumes exactly one extra byte from the delegate", () -> {
            ChunkedSource over = new ChunkedSource(random(10, 6), 3);
            drain(new LimitedSource(over, 5), 64);
            eq(6, over.bytesServed());
            ChunkedSource exact = new ChunkedSource(random(10, 6), 3);
            drain(new LimitedSource(exact, 10), 64);
            eq(10, exact.bytesServed());
        });
        check("end of data is sticky", () -> {
            LimitedSource l = new LimitedSource(new ChunkedSource(bytes(1, 2), 1), 5);
            readAll(l, 4);
            eq(-1, l.read(new byte[4], 0, 4));
            eq(-1, l.read(new byte[4], 0, 4));
        });
        check("a negative limit is rejected", () ->
            expect(IllegalArgumentException.class, () -> new LimitedSource(new ChunkedSource(new byte[0], 1), -1)));

        System.out.println("== HexDecodingSource ==");
        check("decodes upper and lower case digits regardless of how the text is chunked or read", () -> {
            byte[] expected = bytes(0xDE, 0xAD, 0xBE, 0xEF, 0x01);
            for (int chunk : new int[] {1, 2, 3, 5, 64}) {
                for (int buf : new int[] {1, 2, 3, 64}) {
                    with("chunk=" + chunk + " buf=" + buf,
                        () -> eqBytes(expected, readAll(new HexDecodingSource(new ChunkedSource(ascii("DEADbeef01"), chunk)), buf)));
                }
            }
        });
        check("ASCII whitespace is ignored anywhere", () -> {
            for (int chunk : new int[] {1, 2, 3, 64}) {
                with("chunk=" + chunk, () -> eqBytes(bytes(0xDE, 0xAD, 0xBE, 0xEF),
                    readAll(new HexDecodingSource(new ChunkedSource(ascii(" d e\nad\r\n be\tef \n"), chunk)), 3)));
            }
        });
        check("invalid characters are rejected", () -> {
            for (String bad : new String[] {"0G", "zz", "\u00e9a", "12-3"}) {
                for (int chunk : new int[] {1, 64}) {
                    with("input=" + bad + " chunk=" + chunk, () -> {
                        Drained d = drain(new HexDecodingSource(new ChunkedSource(ascii(bad), chunk)), 8);
                        require(d.error() instanceof MalformedHexException, "error was " + d.error());
                    });
                }
            }
        });
        check("an odd number of digits is rejected only after every complete byte has been delivered", () -> {
            for (int chunk : new int[] {1, 64}) {
                for (int buf : new int[] {1, 64}) {
                    with("chunk=" + chunk + " buf=" + buf, () -> {
                        Drained d = drain(new HexDecodingSource(new ChunkedSource(ascii("ABC"), chunk)), buf);
                        require(d.error() instanceof MalformedHexException, "error was " + d.error());
                        eqBytes(bytes(0xAB), d.data());
                        Drained one = drain(new HexDecodingSource(new ChunkedSource(ascii("A"), chunk)), buf);
                        require(one.error() instanceof MalformedHexException, "error was " + one.error());
                        eq(0, one.data().length);
                    });
                }
            }
        });
        check("empty and whitespace-only input are an empty stream", () -> {
            eq(0, readAll(new HexDecodingSource(new ChunkedSource(new byte[0], 3)), 4).length);
            eq(0, readAll(new HexDecodingSource(new ChunkedSource(ascii(" \n\t "), 1)), 4).length);
        });
        check("a long, line-wrapped, oddly chunked document round-trips; end of data is sticky", () -> {
            byte[] payload = random(5000, 7);
            HexDecodingSource h = new HexDecodingSource(new ChunkedSource(hex(payload, 64), 13));
            eqBytes(payload, readAll(h, 100));
            eq(-1, h.read(new byte[4], 0, 4));
        });

        System.out.println("== ChecksumSource ==");
        check("valid payloads are delivered without the trailer, whatever the fragmentation", () -> {
            for (int len : new int[] {0, 1, 3, 4, 5, 100, 1000}) {
                for (int chunk : new int[] {1, 2, 3, 100}) {
                    for (int buf : new int[] {1, 7, 64}) {
                        with("len=" + len + " chunk=" + chunk + " buf=" + buf, () -> {
                            byte[] payload = random(len, len);
                            eqBytes(payload, readAll(new ChecksumSource(new ChunkedSource(withCrc(payload), chunk)), buf));
                        });
                    }
                }
            }
        });
        check("a corrupted payload is delivered, then the end of data raises ChecksumMismatchException every time", () -> {
            byte[] wire = withCrc(ascii("hello world"));
            wire[0] ^= 0x01;
            for (int chunk : new int[] {1, 5, 64}) {
                with("chunk=" + chunk, () -> {
                    ChecksumSource c = new ChecksumSource(new ChunkedSource(wire, chunk));
                    Drained d = drain(c, 4);
                    require(d.error() instanceof ChecksumMismatchException, "error was " + d.error());
                    eqBytes(Arrays.copyOf(wire, 11), d.data());
                    expect(ChecksumMismatchException.class, () -> c.read(new byte[4], 0, 4));
                    expect(ChecksumMismatchException.class, () -> c.read(new byte[4], 0, 4));
                });
            }
        });
        check("a corrupted trailer is detected too", () -> {
            byte[] wire = withCrc(ascii("hello world"));
            wire[wire.length - 1] ^= 0x40;
            Drained d = drain(new ChecksumSource(new ChunkedSource(wire, 3)), 16);
            require(d.error() instanceof ChecksumMismatchException, "error was " + d.error());
            eqBytes(ascii("hello world"), d.data());
        });
        check("data shorter than the 4-byte trailer is a ChecksumMismatchException with nothing delivered", () -> {
            for (byte[] wire : new byte[][] {new byte[0], bytes(1), bytes(1, 2, 3)}) {
                for (int chunk : new int[] {1, 64}) {
                    with("wire length " + wire.length + " chunk=" + chunk, () -> {
                        Drained d = drain(new ChecksumSource(new ChunkedSource(wire, chunk)), 8);
                        require(d.error() instanceof ChecksumMismatchException, "error was " + d.error());
                        eq(0, d.data().length);
                    });
                }
            }
        });
        check("after a successful end of data, further reads keep returning -1", () -> {
            ChecksumSource c = new ChecksumSource(new ChunkedSource(withCrc(bytes(1, 2, 3)), 2));
            readAll(c, 8);
            eq(-1, c.read(new byte[4], 0, 4));
            eq(-1, c.read(new byte[4], 0, 4));
        });

        System.out.println("== Rules shared by every decorator ==");
        List<Case> cases = List.of(
            new Case("CountingSource", CountingSource::new, bytes(1, 2, 3)),
            new Case("LimitedSource", s -> new LimitedSource(s, 100), bytes(1, 2, 3)),
            new Case("HexDecodingSource", HexDecodingSource::new, ascii("010203")),
            new Case("ChecksumSource", ChecksumSource::new, withCrc(bytes(1, 2, 3))));
        for (Case c : cases) {
            check(c.name + ": close() closes the delegate exactly once, however often it is called", () -> {
                ChunkedSource src = new ChunkedSource(c.wire, 2);
                ByteSource d = c.wrap.apply(src);
                d.close();
                d.close();
                d.close();
                eq(1, src.closeCalls());
            });
            check(c.name + ": read after close() fails with IOException", () -> {
                ByteSource d = c.wrap.apply(new ChunkedSource(c.wire, 2));
                d.close();
                expect(IOException.class, () -> d.read(new byte[4], 0, 4));
            });
            check(c.name + ": a failing delegate close() propagates once, then the decorator is closed", () -> {
                ChunkedSource src = new ChunkedSource(c.wire, 2).failingOnClose();
                ByteSource d = c.wrap.apply(src);
                expect(IOException.class, d::close);
                d.close();
                eq(1, src.closeCalls());
                expect(IOException.class, () -> d.read(new byte[4], 0, 4));
            });
            check(c.name + ": null delegate and bad read arguments are rejected; len 0 never touches the delegate", () -> {
                expect(NullPointerException.class, () -> c.wrap.apply(null));
                ChunkedSource src = new ChunkedSource(c.wire, 2);
                ByteSource d = c.wrap.apply(src);
                expect(NullPointerException.class, () -> d.read(null, 0, 1));
                expect(IndexOutOfBoundsException.class, () -> d.read(new byte[4], -1, 1));
                expect(IndexOutOfBoundsException.class, () -> d.read(new byte[4], 0, -1));
                expect(IndexOutOfBoundsException.class, () -> d.read(new byte[4], 3, 2));
                eq(0, d.read(new byte[4], 0, 0));
                eq(0, src.readCalls());
            });
        }

        System.out.println("== Stacking decorators ==");
        check("hex -> checksum -> limit -> count pipeline over a 7-byte-chunk source", () -> {
            byte[] payload = random(1000, 42);
            ChunkedSource src = new ChunkedSource(hex(withCrc(payload), 64), 7);
            CountingSource top = new CountingSource(new LimitedSource(new ChecksumSource(new HexDecodingSource(src)), 2000));
            eqBytes(payload, readAll(top, 33));
            eq(1000L, top.bytesRead());
            top.close();
            top.close();
            eq(1, src.closeCalls());
        });
        check("a checksum failure surfaces through the whole stack; bytes already delivered are counted", () -> {
            byte[] payload = random(300, 43);
            byte[] wire = withCrc(payload);
            wire[10] ^= 0x55;
            CountingSource top = new CountingSource(new LimitedSource(new ChecksumSource(new HexDecodingSource(
                new ChunkedSource(hex(wire, 0), 5))), 2000));
            Drained d = drain(top, 50);
            require(d.error() instanceof ChecksumMismatchException, "error was " + d.error());
            eq(300L, top.bytesRead());
        });
        check("malformed hex surfaces through the whole stack", () -> {
            byte[] text = hex(withCrc(random(50, 44)), 0);
            text[20] = '#';
            CountingSource top = new CountingSource(new ChecksumSource(new HexDecodingSource(new ChunkedSource(text, 9))));
            Drained d = drain(top, 16);
            require(d.error() instanceof MalformedHexException, "error was " + d.error());
        });
        check("order matters: a counter INSIDE a limiter sees the probe byte, one OUTSIDE does not", () -> {
            byte[] payload = random(10, 45);
            CountingSource inner = new CountingSource(new ChunkedSource(payload, 3));
            LimitedSource limitedOverInner = new LimitedSource(inner, 5);
            Drained a = drain(limitedOverInner, 4);
            require(a.error() instanceof PayloadTooLargeException, "error was " + a.error());
            eq(6L, inner.bytesRead());

            CountingSource outer = new CountingSource(new LimitedSource(new ChunkedSource(payload, 3), 5));
            Drained b = drain(outer, 4);
            require(b.error() instanceof PayloadTooLargeException, "error was " + b.error());
            eq(5L, outer.bytesRead());
        });

        System.out.println();
        System.out.println(failures == 0 ? "ALL CHECKS PASSED" : failures + " CHECK(S) FAILED");
        System.exit(failures == 0 ? 0 : 1);
    }

    // ------------------------------------------------------------------------------------------
    record Case(String name, Function<ChunkedSource, ByteSource> wrap, byte[] wire) {}

    interface Body { void run() throws Throwable; }

    static void check(String label, Body body) {
        try {
            body.run();
            System.out.println("  PASS  " + label);
        } catch (Throwable t) {
            failures++;
            Throwable root = t;
            while (root.getCause() != null && !(root instanceof AssertionError)) root = root.getCause();
            System.out.println("  FAIL  " + label);
            System.out.println("          -> " + root.getClass().getSimpleName() + ": " + root.getMessage());
        }
    }

    /** Adds parameter context to any failure inside a loop. */
    static void with(String context, Body body) throws Throwable {
        try {
            body.run();
        } catch (AssertionError e) {
            throw new AssertionError("[" + context + "] " + e.getMessage());
        } catch (Exception e) {
            throw new AssertionError("[" + context + "] " + e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    static void expect(Class<? extends Throwable> type, Body body) throws Throwable {
        try {
            body.run();
        } catch (Throwable t) {
            if (type.isInstance(t)) return;
            throw new AssertionError("expected " + type.getSimpleName() + " but got " + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
        throw new AssertionError("expected " + type.getSimpleName() + " but nothing was thrown");
    }

    static void eq(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("expected " + expected + " but was " + actual);
    }

    static void eqBytes(byte[] expected, byte[] actual) {
        if (!Arrays.equals(expected, actual)) {
            throw new AssertionError("expected " + expected.length + " bytes " + abbreviate(expected) + " but got "
                + actual.length + " bytes " + abbreviate(actual));
        }
    }

    static String abbreviate(byte[] b) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < Math.min(b.length, 12); i++) sb.append(i == 0 ? "" : " ").append(String.format("%02x", b[i] & 0xFF));
        return sb.append(b.length > 12 ? " ...]" : "]").toString();
    }

    static void require(boolean c, String m) { if (!c) throw new AssertionError(m); }
}
