import java.util.concurrent.CompletableFuture;

// DO NOT MODIFY - modern Target interface
public interface GeoService {
    CompletableFuture<Coordinates> locate(Address address);
}
