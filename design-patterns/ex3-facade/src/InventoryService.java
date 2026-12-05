// DO NOT MODIFY
public interface InventoryService {
    boolean reserve(String itemId, int quantity);
    void release(String itemId, int quantity);
}
