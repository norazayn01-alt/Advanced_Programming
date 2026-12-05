import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

// DO NOT MODIFY - 2009 vendor library
/**
 * Legacy 2009 geocoding client.
 *
 * <p>Documented vendor quirks:
 * <ul>
 *   <li><b>Query format:</b> expects uppercase {@code STREET,CITY,CC} with each segment trimmed and
 *       containing no internal commas (invalid formats yield error code 400).</li>
 *   <li><b>Units:</b> callbacks deliver latitude and longitude in integer microdegrees
 *       ({@code degrees * 1_000_000}).</li>
 *   <li><b>Non-re-entrant:</b> only ONE {@code geocode} call may be in flight at any time. Calling
 *       {@code geocode} before the previous request completes throws {@link IllegalStateException}
 *       and records a concurrency violation.</li>
 *   <li><b>Error codes:</b> {@code 404} = address not found; {@code 429} = rate limited with optional
 *       {@code RETRY_AFTER=<n>} token in message; other non-200 codes indicate vendor failures.</li>
 *   <li><b>Unreliable transport:</b> some calls may drop their response and never invoke the callback.</li>
 * </ul>
 */
public class LegacyGeocoder {
    private final AtomicBoolean active = new AtomicBoolean(false);
    private final AtomicInteger concurrencyViolations = new AtomicInteger(0);
    private final AtomicInteger callCount = new AtomicInteger(0);
    private final Map<String, int[]> knownLocations = new ConcurrentHashMap<>();
    private final Map<String, ErrorSpec> forcedErrors = new ConcurrentHashMap<>();
    private final Map<String, Boolean> droppedQueries = new ConcurrentHashMap<>();
    private final ExecutorService vendorExecutor = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "legacy-geocoder-vendor");
        t.setDaemon(true);
        return t;
    });
    private volatile long simulatedLatencyMillis = 10;

    public record ErrorSpec(int code, String message) {
    }

    public void registerLocation(String canonicalQuery, double latDegrees, double lonDegrees) {
        knownLocations.put(canonicalQuery, new int[]{
                (int) Math.round(latDegrees * 1_000_000.0),
                (int) Math.round(lonDegrees * 1_000_000.0)
        });
    }

    public void forceError(String canonicalQuery, int statusCode, String message) {
        forcedErrors.put(canonicalQuery, new ErrorSpec(statusCode, message));
    }

    public void forceDrop(String canonicalQuery) {
        droppedQueries.put(canonicalQuery, Boolean.TRUE);
    }

    public void setSimulatedLatencyMillis(long millis) {
        this.simulatedLatencyMillis = millis;
    }

    public int concurrencyViolations() {
        return concurrencyViolations.get();
    }

    public int callCount() {
        return callCount.get();
    }

    public void geocode(String query, LegacyGeocodeCallback callback) {
        if (!active.compareAndSet(false, true)) {
            concurrencyViolations.incrementAndGet();
            throw new IllegalStateException("LegacyGeocoder is non-re-entrant: concurrent call detected");
        }
        callCount.incrementAndGet();

        vendorExecutor.submit(() -> {
            try {
                if (simulatedLatencyMillis > 0) {
                    Thread.sleep(simulatedLatencyMillis);
                }
                if (query == null || !query.equals(query.toUpperCase()) || query.split(",", -1).length != 3) {
                    active.set(false);
                    callback.onError(400, "MALFORMED_QUERY: " + query);
                    return;
                }
                if (droppedQueries.containsKey(query)) {
                    // Simulates lost network packet: callback is never invoked
                    active.set(false);
                    return;
                }
                ErrorSpec err = forcedErrors.get(query);
                if (err != null) {
                    active.set(false);
                    callback.onError(err.code(), err.message());
                    return;
                }
                int[] coords = knownLocations.get(query);
                if (coords == null) {
                    active.set(false);
                    callback.onError(404, "NOT_FOUND");
                    return;
                }
                active.set(false);
                callback.onSuccess(coords[0], coords[1]);
            } catch (InterruptedException e) {
                active.set(false);
                Thread.currentThread().interrupt();
            }
        });
    }
}
