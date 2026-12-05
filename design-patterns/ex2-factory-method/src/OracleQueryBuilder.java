import java.util.ArrayList;
import java.util.List;

public class OracleQueryBuilder extends QueryBuilder {
    @Override
    protected SqlDialect createDialect() {
        return new OracleDialect();
    }

    @Override
    protected UpsertDialect createUpsertDialect() {
        return (d, table, keys, values) -> {
            List<String> allCols = new ArrayList<>(keys.size() + values.size());
            allCols.addAll(keys);
            allCols.addAll(values);

            List<String> srcPairs = new ArrayList<>(allCols.size());
            for (int i = 0; i < allCols.size(); i++) {
                srcPairs.add(d.placeholder(i + 1) + " AS " + d.quote(allCols.get(i)));
            }
            String onClause = String.join(" AND ",
                    keys.stream().map(k -> "t." + d.quote(k) + " = s." + d.quote(k)).toList());
            String setClause = String.join(", ",
                    values.stream().map(v -> "t." + d.quote(v) + " = s." + d.quote(v)).toList());
            String insertCols = String.join(", ", allCols.stream().map(d::quote).toList());
            String insertVals = String.join(", ", allCols.stream().map(c -> "s." + d.quote(c)).toList());

            return "MERGE INTO " + d.quote(table) + " t"
                    + " USING (SELECT " + String.join(", ", srcPairs) + " FROM DUAL) s"
                    + " ON (" + onClause + ")"
                    + " WHEN MATCHED THEN UPDATE SET " + setClause
                    + " WHEN NOT MATCHED THEN INSERT (" + insertCols + ") VALUES (" + insertVals + ")";
        };
    }
}
