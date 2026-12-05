import java.util.ArrayList;
import java.util.List;

public class PostgresQueryBuilder extends QueryBuilder {
    @Override
    protected SqlDialect createDialect() {
        return new PostgresDialect();
    }

    @Override
    protected UpsertDialect createUpsertDialect() {
        return (d, table, keys, values) -> {
            List<String> allCols = new ArrayList<>(keys.size() + values.size());
            allCols.addAll(keys);
            allCols.addAll(values);

            List<String> quotedAll = allCols.stream().map(d::quote).toList();
            List<String> placeholders = new ArrayList<>(allCols.size());
            for (int i = 1; i <= allCols.size(); i++) {
                placeholders.add(d.placeholder(i));
            }
            List<String> quotedKeys = keys.stream().map(d::quote).toList();
            List<String> updates = values.stream()
                    .map(v -> d.quote(v) + " = EXCLUDED." + d.quote(v))
                    .toList();

            return "INSERT INTO " + d.quote(table)
                    + " (" + String.join(", ", quotedAll) + ")"
                    + " VALUES (" + String.join(", ", placeholders) + ")"
                    + " ON CONFLICT (" + String.join(", ", quotedKeys) + ")"
                    + " DO UPDATE SET " + String.join(", ", updates);
        };
    }
}
