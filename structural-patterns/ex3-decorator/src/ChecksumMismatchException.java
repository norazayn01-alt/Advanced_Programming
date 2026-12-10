import java.io.IOException;

public class ChecksumMismatchException extends IOException {
    public ChecksumMismatchException(String message) { super(message); }
}
