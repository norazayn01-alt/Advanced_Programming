import java.util.ArrayList;
import java.util.List;

public class MySqlQueryBuilder extends QueryBuilder {
    @Override
    protected SqlDialect createDialect() {
        return new MySqlDialect();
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
            List<String> updates = values.stream()
                    .map(v -> d.quote(v) + " = VALUES(" + d.quote(v) + ")")
                    .toList();

            return "INSERT INTO " + d.quote(table)
                    + " (" + String.join(", ", quotedAll) + ")"
                    + " VALUES (" + String.join(", ", placeholders) + ")"
                    + " ON DUPLICATE KEY UPDATE " + String.join(", ", updates);
        };
    }
}
