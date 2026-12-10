import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** PART C - a protection proxy enforcing role-based access and pre-subject auditing. */
public class AccessControlBlobStore implements BlobStore {
    private final BlobStore subject;
    private final Supplier<Role> currentRole;
    private final Consumer<String> audit;

    public AccessControlBlobStore(BlobStore subject, Supplier<Role> currentRole, Consumer<String> audit) {
        this.subject = Objects.requireNonNull(subject, "subject must not be null");
        this.currentRole = Objects.requireNonNull(currentRole, "currentRole must not be null");
        this.audit = Objects.requireNonNull(audit, "audit must not be null");
    }

    @Override
    public byte[] read(String key) throws StoreException {
        authorize(Role.READER, "read", key);
        return subject.read(key);
    }

    @Override
    public void write(String key, byte[] data) throws StoreException {
        authorize(Role.WRITER, "write", key);
        subject.write(key, data);
    }

    @Override
    public void delete(String key) throws StoreException {
        authorize(Role.ADMIN, "delete", key);
        subject.delete(key);
    }

    @Override
    public boolean exists(String key) throws StoreException {
        authorize(Role.READER, "exists", key);
        return subject.exists(key);
    }

    private void authorize(Role required, String operation, String key) {
        Role role = currentRole.get();
        boolean allowed = role != null && role.ordinal() >= required.ordinal();
        audit.accept((allowed ? "ALLOWED " : "DENIED ") + role + " " + operation + " " + key);
        if (!allowed) {
            throw new AccessDeniedException("Role " + role + " is not allowed to " + operation + " " + key);
        }
    }
}
