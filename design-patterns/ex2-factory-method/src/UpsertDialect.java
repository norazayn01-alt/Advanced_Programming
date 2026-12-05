import java.util.List;

/**
 * Stretch: separate product interface for dialect-specific UPSERT syntax,
 * keeping SqlDialect focused on SELECT/INSERT primitives.
 */
public interface UpsertDialect {
    String formatUpsert(
            SqlDialect dialect,
            String table,
            List<String> keyColumns,
            List<String> valueColumns
    );
}
