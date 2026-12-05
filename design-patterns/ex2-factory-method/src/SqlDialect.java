// DO NOT MODIFY - Product interface
public interface SqlDialect {
    String quote(String identifier);
    String placeholder(int index);
    String paginate(String sql, int limit, int offset);
}
