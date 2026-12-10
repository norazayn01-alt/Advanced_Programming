/** The SUBJECT interface that every proxy in this exercise implements. DO NOT MODIFY. */
public interface BlobStore {
    byte[] read(String key) throws StoreException;

    void write(String key, byte[] data) throws StoreException;

    void delete(String key) throws StoreException;

    boolean exists(String key) throws StoreException;
}
