import java.util.List;

// DO NOT MODIFY - Query specification value object
public record SelectSpec(
        String table,
        List<String> columns,
        List<String> filters,
        String orderBy,
        int limit,
        int offset
) {
    public SelectSpec {
        columns = columns == null ? List.of() : List.copyOf(columns);
        filters = filters == null ? List.of() : List.copyOf(filters);
    }

    public SelectSpec(String table, List<String> columns) {
        this(table, columns, List.of(), null, 0, 0);
    }

    public SelectSpec(String table, List<String> columns, List<String> filters, String orderBy) {
        this(table, columns, filters, orderBy, 0, 0);
    }
}
