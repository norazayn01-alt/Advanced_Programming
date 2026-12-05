import java.io.Closeable;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;

// DO NOT MODIFY - 2009 vendor resource-owning cursor
public class LegacyRecordCursor implements Closeable {
    private final List<LegacyRecord> records;
    private int index = 0;
    private boolean closed = false;
    private final AtomicInteger fetchedCount = new AtomicInteger(0);
    private final AtomicInteger closeCount = new AtomicInteger(0);

    public LegacyRecordCursor(List<LegacyRecord> records) {
        this.records = List.copyOf(records);
    }

    public boolean hasNext() {
        ensureOpen();
        return index < records.size();
    }

    public LegacyRecord next() {
        ensureOpen();
        if (index >= records.size()) {
            throw new NoSuchElementException("Cursor exhausted");
        }
        fetchedCount.incrementAndGet();
        return records.get(index++);
    }

    @Override
    public void close() {
        closed = true;
        closeCount.incrementAndGet();
    }

    public int fetchedCount() {
        return fetchedCount.get();
    }

    public int closeCount() {
        return closeCount.get();
    }

    public boolean isClosed() {
        return closed;
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("LegacyRecordCursor is already closed");
        }
    }
}
