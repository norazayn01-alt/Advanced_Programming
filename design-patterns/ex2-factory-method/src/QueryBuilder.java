import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Creator in the Factory Method pattern.
 * Defines dialect-agnostic SQL template methods (select, insert, upsert)
 * and delegates dialect creation to concrete subclasses via createDialect().
 */
public abstract class QueryBuilder {
    private volatile SqlDialect cachedDialect;

    protected abstract SqlDialect createDialect();

    /**
     * Optional factory hook for the stretch upsert capability.
     */
    protected UpsertDialect createUpsertDialect() {
        return null;
    }

    /**
     * Lazily obtains and caches the dialect once per builder instance in a thread-safe manner.
     */
    public final SqlDialect dialect() {
        SqlDialect local = cachedDialect;
        if (local == null) {
            synchronized (this) {
                local = cachedDialect;
                if (local == null) {
                    local = Objects.requireNonNull(createDialect(), "createDialect() must not return null");
                    cachedDialect = local;
                }
            }
        }
        return local;
    }

    public final String select(SelectSpec spec) {
        if (spec == null) {
            throw new IllegalArgumentException("SelectSpec must not be null");
        }
        if (spec.table() == null || spec.table().isBlank()) {
            throw new IllegalArgumentException("table must not be blank");
        }
        if (spec.columns() == null || spec.columns().isEmpty()) {
            throw new IllegalArgumentException("columns must not be empty");
        }
        if (spec.limit() < 0 || spec.offset() < 0) {
            throw new IllegalArgumentException("limit and offset must be non-negative");
        }
        if (spec.offset() > 0 && spec.limit() == 0) {
            throw new IllegalArgumentException("offset > 0 requires limit > 0");
        }

        SqlDialect d = dialect();
        StringBuilder sql = new StringBuilder();
        sql.append("SELECT ")
                .append(joinQuoted(d, spec.columns()))
                .append(" FROM ")
                .append(d.quote(spec.table()));

        if (!spec.filters().isEmpty()) {
            sql.append(" WHERE ");
            for (int i = 0; i < spec.filters().size(); i++) {
                if (i > 0) {
                    sql.append(" AND ");
                }
                sql.append(d.quote(spec.filters().get(i)))
                        .append(" = ")
                        .append(d.placeholder(i + 1));
            }
        }

        if (spec.orderBy() != null && !spec.orderBy().isBlank()) {
            sql.append(" ORDER BY ").append(d.quote(spec.orderBy()));
        }

        if (spec.limit() > 0) {
            return d.paginate(sql.toString(), spec.limit(), spec.offset());
        }
        return sql.toString();
    }

    public final String insert(String table, List<String> columns) {
        if (table == null || table.isBlank()) {
            throw new IllegalArgumentException("table must not be blank");
        }
        if (columns == null || columns.isEmpty()) {
            throw new IllegalArgumentException("columns must not be empty");
        }

        SqlDialect d = dialect();
        List<String> placeholders = new ArrayList<>(columns.size());
        for (int i = 1; i <= columns.size(); i++) {
            placeholders.add(d.placeholder(i));
        }

        return "INSERT INTO "
                + d.quote(table)
                + " (" + joinQuoted(d, columns) + ")"
                + " VALUES (" + String.join(", ", placeholders) + ")";
    }

    /**
     * Stretch template method delegating dialect-specific UPSERT generation to UpsertDialect.
     */
    public final String upsert(String table, List<String> keyColumns, List<String> valueColumns) {
        if (table == null || table.isBlank()) {
            throw new IllegalArgumentException("table must not be blank");
        }
        if (keyColumns == null || keyColumns.isEmpty()) {
            throw new IllegalArgumentException("keyColumns must not be empty");
        }
        if (valueColumns == null || valueColumns.isEmpty()) {
            throw new IllegalArgumentException("valueColumns must not be empty");
        }
        UpsertDialect upsertDialect = createUpsertDialect();
        if (upsertDialect == null) {
            throw new UnsupportedOperationException(getClass().getSimpleName() + " does not support upsert");
        }
        return upsertDialect.formatUpsert(dialect(), table, keyColumns, valueColumns);
    }

    private static String joinQuoted(SqlDialect d, List<String> identifiers) {
        List<String> quoted = new ArrayList<>(identifiers.size());
        for (String id : identifiers) {
            quoted.add(d.quote(id));
        }
        return String.join(", ", quoted);
    }
}
