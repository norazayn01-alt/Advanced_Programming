import java.util.ArrayList;
import java.util.List;

public class SqlServerQueryBuilder extends QueryBuilder {
    @Override
    protected SqlDialect createDialect() {
        return new SqlServerDialect();
    }

    @Override
    protected UpsertDialect createUpsertDialect() {
        return (d, table, keys, values) -> {
            List<String> allCols = new ArrayList<>(keys.size() + values.size());
            allCols.addAll(keys);
            allCols.addAll(values);

            List<String> placeholders = new ArrayList<>(allCols.size());
            for (int i = 0; i < allCols.size(); i++) {
                placeholders.add(d.placeholder(i + 1));
            }
            String onClause = String.join(" AND ",
                    keys.stream().map(k -> "t." + d.quote(k) + " = s." + d.quote(k)).toList());
            String setClause = String.join(", ",
                    values.stream().map(v -> "t." + d.quote(v) + " = s." + d.quote(v)).toList());
            String insertCols = String.join(", ", allCols.stream().map(d::quote).toList());
            String insertVals = String.join(", ", allCols.stream().map(c -> "s." + d.quote(c)).toList());

            return "MERGE INTO " + d.quote(table) + " AS t"
                    + " USING (VALUES (" + String.join(", ", placeholders)
                    + ")) AS s (" + insertCols + ")"
                    + " ON (" + onClause + ")"
                    + " WHEN MATCHED THEN UPDATE SET " + setClause
                    + " WHEN NOT MATCHED THEN INSERT (" + insertCols + ") VALUES (" + insertVals + ");";
        };
    }
}
