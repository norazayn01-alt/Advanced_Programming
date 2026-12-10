/** DO NOT MODIFY. */
public class BlobNotFoundException extends StoreException {
    public BlobNotFoundException(String key) { super("no such blob: " + key); }
}
