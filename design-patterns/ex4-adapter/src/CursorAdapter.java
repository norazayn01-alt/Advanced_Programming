import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * Single-use lazy adapter exposing LegacyRecordCursor as Iterable<Entry> and Stream<Entry>,
 * ensuring the underlying cursor is closed at most once on exhaustion, stream close, or adapter close.
 */
public class CursorAdapter implements Iterable<Entry>, AutoCloseable {
    private final LegacyRecordCursor cursor;
    private final AtomicBoolean used = new AtomicBoolean(false);
    private final AtomicBoolean closed = new AtomicBoolean(false);

    public CursorAdapter(LegacyRecordCursor cursor) {
        this.cursor = Objects.requireNonNull(cursor, "cursor must not be null");
    }

    @Override
    public Iterator<Entry> iterator() {
        claimSingleUse();
        return createIterator();
    }

    public Stream<Entry> stream() {
        claimSingleUse();
        Iterator<Entry> it = createIterator();
        Spliterator<Entry> spliterator = Spliterators.spliteratorUnknownSize(
                it, Spliterator.ORDERED | Spliterator.NONNULL);
        return StreamSupport.stream(spliterator, false).onClose(this::close);
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            cursor.close();
        }
    }

    private void claimSingleUse() {
        if (!used.compareAndSet(false, true)) {
            throw new IllegalStateException("CursorAdapter is single-use and has already been consumed");
        }
    }

    private Iterator<Entry> createIterator() {
        return new Iterator<>() {
            @Override
            public boolean hasNext() {
                if (closed.get()) {
                    return false;
                }
                boolean more = cursor.hasNext();
                if (!more) {
                    close();
                }
                return more;
            }

            @Override
            public Entry next() {
                if (!hasNext()) {
                    throw new NoSuchElementException("No more entries in cursor");
                }
                LegacyRecord record = cursor.next();
                return mapRecord(record);
            }
        };
    }

    private static Entry mapRecord(LegacyRecord record) {
        String formattedId = String.format("E-%05d", record.id());
        String trimmedName = record.label() == null ? "" : record.label().trim();
        return new Entry(formattedId, trimmedName);
    }
}
