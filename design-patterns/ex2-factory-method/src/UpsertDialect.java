import java.util.List;


public interface UpsertDialect {
    String formatUpsert(
            SqlDialect dialect,
            String table,
            List<String> keyColumns,
            List<String> valueColumns
    );
}
