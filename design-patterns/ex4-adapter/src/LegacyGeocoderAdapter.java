import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * Object adapter translating the 2009 non-re-entrant, callback-based LegacyGeocoder
 * into the modern async GeoService interface.
 */
public class LegacyGeocoderAdapter implements GeoService, AutoCloseable {
    private static final Pattern RETRY_AFTER_PATTERN = Pattern.compile("RETRY_AFTER=(\\d+)");

    private final LegacyGeocoder geocoder;
    private final Duration timeout;
    private final ConcurrentLinkedQueue<PendingRequest> queue = new ConcurrentLinkedQueue<>();
    private final Object dispatchLock = new Object();
    private boolean inFlight = false;
    private volatile boolean closed = false;

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "geocoder-adapter-dispatcher");
        t.setDaemon(true);
        return t;
    });

    private record PendingRequest(Address address, CompletableFuture<Coordinates> future) {
    }

    public LegacyGeocoderAdapter(LegacyGeocoder geocoder, Duration timeout) {
        this.geocoder = Objects.requireNonNull(geocoder, "geocoder must not be null");
        this.timeout = Objects.requireNonNull(timeout, "timeout must not be null");
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
    }

    @Override
    public CompletableFuture<Coordinates> locate(Address address) {
        Objects.requireNonNull(address, "address must not be null");
        CompletableFuture<Coordinates> future = new CompletableFuture<>();
        if (closed) {
            future.completeExceptionally(new GeoServiceException("GeoService adapter is closed"));
            return future;
        }
        queue.add(new PendingRequest(address, future));
        scheduler.execute(this::dispatchNext);
        return future;
    }

    /**
     * Stretch: lazily processes a stream of addresses while keeping at most 3 requests queued at a time.
     */
    public Stream<Coordinates> locateAll(Stream<Address> addresses) {
        Objects.requireNonNull(addresses, "addresses must not be null");
        Iterator<Address> source = addresses.iterator();
        Deque<CompletableFuture<Coordinates>> window = new ArrayDeque<>(3);

        Iterator<Coordinates> resultIterator = new Iterator<>() {
            @Override
            public boolean hasNext() {
                return !window.isEmpty() || source.hasNext();
            }

            @Override
            public Coordinates next() {
                while (window.size() < 3 && source.hasNext()) {
                    window.addLast(locate(source.next()));
                }
                if (window.isEmpty()) {
                    throw new NoSuchElementException();
                }
                return window.removeFirst().join();
            }
        };

        Spliterator<Coordinates> spliterator = Spliterators.spliteratorUnknownSize(
                resultIterator, Spliterator.ORDERED | Spliterator.NONNULL);
        return StreamSupport.stream(spliterator, false).onClose(addresses::close);
    }

    private void dispatchNext() {
        PendingRequest req;
        synchronized (dispatchLock) {
            if (inFlight || closed) {
                return;
            }
            req = queue.poll();
            if (req == null) {
                return;
            }
            inFlight = true;
        }

        String formattedQuery;
        try {
            formattedQuery = formatQuery(req.address());
        } catch (RuntimeException e) {
            releaseAndAdvance();
            req.future().completeExceptionally(
                    e instanceof GeoServiceException g ? g : new GeoServiceException("Invalid address", e));
            return;
        }

        AtomicBoolean finished = new AtomicBoolean(false);
        ScheduledFuture<?> timeoutTask = scheduler.schedule(() -> {
            if (finished.compareAndSet(false, true)) {
                releaseAndAdvance();
                req.future().completeExceptionally(
                        new GeoServiceException("Legacy geocoder request timed out after " + timeout));
            }
        }, timeout.toMillis(), TimeUnit.MILLISECONDS);

        try {
            geocoder.geocode(formattedQuery, new LegacyGeocodeCallback() {
                @Override
                public void onSuccess(int latMicroDegrees, int lonMicroDegrees) {
                    if (finished.compareAndSet(false, true)) {
                        timeoutTask.cancel(false);
                        releaseAndAdvance();
                        req.future().complete(new Coordinates(
                                latMicroDegrees / 1_000_000.0,
                                lonMicroDegrees / 1_000_000.0
                        ));
                    }
                }

                @Override
                public void onError(int statusCode, String message) {
                    if (finished.compareAndSet(false, true)) {
                        timeoutTask.cancel(false);
                        releaseAndAdvance();
                        req.future().completeExceptionally(translateError(statusCode, message));
                    }
                }
            });
        } catch (RuntimeException e) {
            if (finished.compareAndSet(false, true)) {
                timeoutTask.cancel(false);
                releaseAndAdvance();
                req.future().completeExceptionally(
                        e instanceof GeoServiceException g ? g : new GeoServiceException("Legacy geocoder error", e));
            }
        }
    }

    private void releaseAndAdvance() {
        synchronized (dispatchLock) {
            inFlight = false;
        }
        if (!closed && !queue.isEmpty()) {
            scheduler.execute(this::dispatchNext);
        }
    }

    private static String formatQuery(Address address) {
        String street = cleanPart(address.street(), "street");
        String city = cleanPart(address.city(), "city");
        String country = cleanPart(address.countryCode(), "countryCode");
        return street + "," + city + "," + country;
    }

    private static String cleanPart(String value, String field) {
        if (value == null) {
            throw new GeoServiceException("Address " + field + " must not be null");
        }
        String cleaned = value.trim().replace(",", "").toUpperCase(Locale.ROOT);
        if (cleaned.isEmpty()) {
            throw new GeoServiceException("Address " + field + " must not be blank");
        }
        return cleaned;
    }

    private static GeoServiceException translateError(int statusCode, String message) {
        String safeMsg = message == null ? "" : message;
        if (statusCode == 404) {
            return new AddressNotFoundException("Address not found (404): " + safeMsg);
        }
        if (statusCode == 429) {
            int retryAfter = parseRetryAfter(safeMsg);
            return new RateLimitedException("Rate limited (429): " + safeMsg, retryAfter);
        }
        return new GeoServiceException("Geocoder error " + statusCode + ": " + safeMsg);
    }

    private static int parseRetryAfter(String message) {
        Matcher matcher = RETRY_AFTER_PATTERN.matcher(message);
        if (matcher.find()) {
            try {
                return Integer.parseInt(matcher.group(1));
            } catch (NumberFormatException ignored) {
                return 1;
            }
        }
        return 1;
    }

    @Override
    public void close() {
        closed = true;
        PendingRequest pending;
        while ((pending = queue.poll()) != null) {
            pending.future().completeExceptionally(new GeoServiceException("GeoService adapter closed"));
        }
        scheduler.shutdownNow();
    }
}
