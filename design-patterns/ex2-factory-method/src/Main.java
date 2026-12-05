import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicInteger;

// DO NOT MODIFY - self-checking test harness
public class Main {
    public static void main(String[] args) throws Exception {
        testLazyThreadSafeDialect();
        testNullDialectRejected();
        testValidation();
        testPostgres();
        testOracle();
        testSqlServer();
        testRegistryAndConcurrentRegistration();
        testMySqlExtension();
        testStretchUpsert();
        testNoConcreteCouplingInQueryBuilder();
        System.out.println("ex2-factory-method: ALL CHECKS PASSED");
    }

    private static void testLazyThreadSafeDialect() throws Exception {
        AtomicInteger createdCount = new AtomicInteger();
        QueryBuilder builder = new QueryBuilder() {
            @Override
            protected SqlDialect createDialect() {
                createdCount.incrementAndGet();
                try {
                    Thread.sleep(20);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return new PostgresDialect();
            }
        };

        assertEquals(0, createdCount.get(), "dialect must be created lazily");

        int threads = 32;
        CyclicBarrier barrier = new CyclicBarrier(threads);
        List<SqlDialect> observed = Collections.synchronizedList(new ArrayList<>());
        List<Thread> workers = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            Thread w = new Thread(() -> {
                try {
                    barrier.await();
                    observed.add(builder.dialect());
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            workers.add(w);
            w.start();
        }
        for (Thread w : workers) {
            w.join();
        }

        assertEquals(1, createdCount.get(), "createDialect() must run once per QueryBuilder instance");
        SqlDialect first = observed.get(0);
        for (SqlDialect d : observed) {
            if (d != first) {
                throw new AssertionError("dialect() must return the same instance across threads");
            }
        }
    }

    private static void testNullDialectRejected() {
        QueryBuilder bad = new QueryBuilder() {
            @Override
            protected SqlDialect createDialect() {
                return null;
            }
        };
        assertThrows(NullPointerException.class, bad::dialect, "null createDialect() must throw NPE");
    }

    private static void testValidation() {
        QueryBuilder qb = new PostgresQueryBuilder();
        assertThrows(IllegalArgumentException.class,
                () -> qb.select(new SelectSpec("   ", List.of("id"))),
                "blank table must throw");
        assertThrows(IllegalArgumentException.class,
                () -> qb.select(new SelectSpec("users", List.of())),
                "empty columns must throw");
        assertThrows(IllegalArgumentException.class,
                () -> qb.select(new SelectSpec("users", List.of("id"), List.of(), null, -1, 0)),
                "negative limit must throw");
        assertThrows(IllegalArgumentException.class,
                () -> qb.select(new SelectSpec("users", List.of("id"), List.of(), null, 10, -1)),
                "negative offset must throw");
        assertThrows(IllegalArgumentException.class,
                () -> qb.select(new SelectSpec("users", List.of("id"), List.of(), null, 0, 5)),
                "offset > 0 with limit == 0 must throw");
        assertThrows(IllegalArgumentException.class,
                () -> qb.insert("users", List.of()),
                "insert with empty columns must throw");
        assertThrows(IllegalArgumentException.class,
                () -> qb.dialect().quote("  "),
                "quote blank identifier must throw");
        assertThrows(IllegalArgumentException.class,
                () -> qb.dialect().quote(null),
                "quote null identifier must throw");
    }

    private static void testPostgres() {
        QueryBuilder pg = new PostgresQueryBuilder();
        assertEquals("\"a\"\"b\"", pg.dialect().quote("a\"b"), "Postgres quote escaping");

        String sql1 = pg.select(new SelectSpec("users", List.of("id", "email"),
                List.of("tenant_id", "active"), "created_at", 10, 0));
        assertEquals(
                "SELECT \"id\", \"email\" FROM \"users\" WHERE \"tenant_id\" = $1 AND \"active\" = $2 ORDER BY \"created_at\" LIMIT 10",
                sql1,
                "Postgres select with limit and offset=0"
        );

        String sql2 = pg.select(new SelectSpec("users", List.of("id"), List.of(), null, 20, 40));
        assertEquals(
                "SELECT \"id\" FROM \"users\" LIMIT 20 OFFSET 40",
                sql2,
                "Postgres select with offset > 0"
        );

        assertEquals(
                "INSERT INTO \"users\" (\"id\", \"email\") VALUES ($1, $2)",
                pg.insert("users", List.of("id", "email")),
                "Postgres insert"
        );
    }

    private static void testOracle() {
        QueryBuilder ora = new OracleQueryBuilder();
        assertEquals("\"a\"\"b\"", ora.dialect().quote("a\"b"), "Oracle quote escaping");

        String sql = ora.select(new SelectSpec("orders", List.of("id", "total"),
                List.of("status"), "id", 15, 0));
        assertEquals(
                "SELECT \"id\", \"total\" FROM \"orders\" WHERE \"status\" = :1 ORDER BY \"id\" OFFSET 0 ROWS FETCH NEXT 15 ROWS ONLY",
                sql,
                "Oracle select always emits OFFSET ... FETCH NEXT"
        );

        assertEquals(
                "INSERT INTO \"orders\" (\"id\", \"total\") VALUES (:1, :2)",
                ora.insert("orders", List.of("id", "total")),
                "Oracle insert"
        );
    }

    private static void testSqlServer() {
        QueryBuilder ms = new SqlServerQueryBuilder();
        assertEquals("[a]]b]", ms.dialect().quote("a]b"), "SQL Server quote escaping");

        assertThrows(IllegalStateException.class,
                () -> ms.select(new SelectSpec("orders", List.of("id"), List.of(), null, 10, 0)),
                "SQL Server pagination without ORDER BY must throw IllegalStateException");

        String sql = ms.select(new SelectSpec("orders", List.of("id", "total"),
                List.of("customer_id", "state"), "id", 10, 20));
        assertEquals(
                "SELECT [id], [total] FROM [orders] WHERE [customer_id] = @p1 AND [state] = @p2 ORDER BY [id] OFFSET 20 ROWS FETCH NEXT 10 ROWS ONLY",
                sql,
                "SQL Server select with ORDER BY and paging"
        );

        assertEquals(
                "INSERT INTO [orders] ([id], [total]) VALUES (@p1, @p2)",
                ms.insert("orders", List.of("id", "total")),
                "SQL Server insert"
        );
    }

    private static void testRegistryAndConcurrentRegistration() throws Exception {
        Set<String> initial = QueryBuilders.names();
        if (!initial.containsAll(Set.of("postgres", "oracle", "sqlserver"))) {
            throw new AssertionError("Built-in dialects missing: " + initial);
        }

        QueryBuilder a = QueryBuilders.forName("  POSTGRES ");
        QueryBuilder b = QueryBuilders.forName("postgres");
        if (a == b) {
            throw new AssertionError("forName must return a new QueryBuilder instance each call");
        }
        assertThrows(IllegalArgumentException.class, () -> QueryBuilders.forName("unknown"), "unknown dialect must throw");

        int threads = 16;
        CyclicBarrier barrier = new CyclicBarrier(threads);
        List<Thread> workers = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            final int id = i;
            Thread w = new Thread(() -> {
                try {
                    barrier.await();
                    QueryBuilders.register("  custom_" + id + " ", PostgresQueryBuilder::new);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            workers.add(w);
            w.start();
        }
        for (Thread w : workers) {
            w.join();
        }
        for (int i = 0; i < threads; i++) {
            QueryBuilder custom = QueryBuilders.forName("CUSTOM_" + i);
            if (!(custom instanceof PostgresQueryBuilder)) {
                throw new AssertionError("Expected PostgresQueryBuilder for custom_" + i);
            }
        }
    }

    private static void testMySqlExtension() {
        QueryBuilders.register("mysql", MySqlQueryBuilder::new);
        QueryBuilder mysql = QueryBuilders.forName("MySQL");
        assertEquals("`a``b`", mysql.dialect().quote("a`b"), "MySQL quote escaping");

        String sql = mysql.select(new SelectSpec("items", List.of("id", "sku"),
                List.of("sku"), "id", 5, 10));
        assertEquals(
                "SELECT `id`, `sku` FROM `items` WHERE `sku` = ? ORDER BY `id` LIMIT 5 OFFSET 10",
                sql,
                "MySQL select"
        );
        assertEquals(
                "INSERT INTO `items` (`id`, `sku`) VALUES (?, ?)",
                mysql.insert("items", List.of("id", "sku")),
                "MySQL insert"
        );
    }

    private static void testStretchUpsert() {
        String pgUpsert = QueryBuilders.forName("postgres")
                .upsert("users", List.of("id"), List.of("name"));
        assertEquals(
                "INSERT INTO \"users\" (\"id\", \"name\") VALUES ($1, $2) ON CONFLICT (\"id\") DO UPDATE SET \"name\" = EXCLUDED.\"name\"",
                pgUpsert,
                "Postgres upsert"
        );

        String mysqlUpsert = QueryBuilders.forName("mysql")
                .upsert("users", List.of("id"), List.of("name"));
        assertEquals(
                "INSERT INTO `users` (`id`, `name`) VALUES (?, ?) ON DUPLICATE KEY UPDATE `name` = VALUES(`name`)",
                mysqlUpsert,
                "MySQL upsert"
        );

        String msUpsert = QueryBuilders.forName("sqlserver")
                .upsert("users", List.of("id"), List.of("name"));
        if (!msUpsert.startsWith("MERGE INTO [users]")) {
            throw new AssertionError("SQL Server upsert must use MERGE: " + msUpsert);
        }
    }

    private static void testNoConcreteCouplingInQueryBuilder() throws Exception {
        Path qbSource = Path.of("src", "QueryBuilder.java");
        if (Files.exists(qbSource)) {
            String src = Files.readString(qbSource);
            if (src.contains("Postgres") || src.contains("Oracle") || src.contains("SqlServer") || src.contains("MySql")) {
                throw new AssertionError("QueryBuilder must not mention any concrete dialect");
            }
        }
    }

    private static void assertEquals(Object expected, Object actual, String message) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError(message + "\n  expected: " + expected + "\n  actual:   " + actual);
        }
    }

    private static void assertThrows(Class<? extends Throwable> expectedType, Runnable action, String message) {
        try {
            action.run();
        } catch (Throwable t) {
            if (expectedType.isInstance(t)) {
                return;
            }
            throw new AssertionError(message + " | wrong exception type: " + t.getClass().getName(), t);
        }
        throw new AssertionError(message + " | expected " + expectedType.getSimpleName() + " but nothing thrown");
    }
}
