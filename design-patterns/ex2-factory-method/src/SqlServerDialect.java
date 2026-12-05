import java.util.Locale;

public final class SqlServerDialect implements SqlDialect {
    @Override
    public String quote(String identifier) {
        if (identifier == null || identifier.isBlank()) {
            throw new IllegalArgumentException("identifier must not be null or blank");
        }
        return "[" + identifier.replace("]", "]]") + "]";
    }

    @Override
    public String placeholder(int index) {
        if (index < 1) {
            throw new IllegalArgumentException("placeholder index must be >= 1");
        }
        return "@p" + index;
    }

    @Override
    public String paginate(String sql, int limit, int offset) {
        if (limit <= 0 || offset < 0) {
            throw new IllegalArgumentException("limit must be > 0 and offset >= 0");
        }
        if (sql == null || !sql.toUpperCase(Locale.ROOT).contains("ORDER BY")) {
            throw new IllegalStateException("SQL Server pagination requires an ORDER BY clause");
        }
        return sql + " OFFSET " + offset + " ROWS FETCH NEXT " + limit + " ROWS ONLY";
    }
}
