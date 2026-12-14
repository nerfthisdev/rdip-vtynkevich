package com.rbdip.bookstore.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class NameSplitMigrationTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("bookstore_name_split")
            .withUsername("bookstore")
            .withPassword("bookstore");

    @Test
    void preservesNamesAndSupportsOldAndNewWritersBeforeContract() {
        PGSimpleDataSource dataSource = dataSource();
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        migrate(dataSource, "2");
        seedNames(jdbc);
        List<CustomerSnapshot> original = snapshots(jdbc, false);

        migrate(dataSource, "3");

        assertThat(jdbc.queryForObject("SELECT count(*) FROM customers WHERE first_name IS NULL", Integer.class))
                .isEqualTo(original.size());
        long oldWriter = insertLegacy(jdbc, "Old Writer");
        assertParts(jdbc, oldWriter, "Old", "Writer", "Old Writer");
        jdbc.update("UPDATE customers SET full_name = ? WHERE id = ?", "Changed  Name ", oldWriter);
        assertParts(jdbc, oldWriter, "Changed", " Name ", "Changed  Name ");
        List<CustomerSnapshot> beforeBackfill = snapshots(jdbc, false);

        migrate(dataSource, "4");

        assertThat(snapshots(jdbc, true)).isEqualTo(beforeBackfill);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM customers WHERE first_name IS NULL OR last_name IS NULL
                """, Integer.class)).isZero();
        long newWriter = jdbc.queryForObject("""
                INSERT INTO customers (first_name, last_name, address, phone)
                VALUES ('New', 'Writer', NULL, NULL) RETURNING id
                """, Long.class);
        assertParts(jdbc, newWriter, "New", "Writer", "New Writer");
        jdbc.update("UPDATE customers SET first_name = ?, last_name = ? WHERE id = ?",
                "Updated", " Writer ", newWriter);
        assertParts(jdbc, newWriter, "Updated", " Writer ", "Updated  Writer ");
        long lateOldWriter = insertLegacy(jdbc, "Post Backfill");
        assertParts(jdbc, lateOldWriter, "Post", "Backfill", "Post Backfill");
        assertConflictingWritesAreRejected(jdbc, oldWriter);
        List<CustomerSnapshot> beforeContract = snapshots(jdbc, false);
        long orderedCustomer = original.get(0).id();
        jdbc.update("INSERT INTO orders (customer_id, status) VALUES (?, 'paid')", orderedCustomer);

        migrate(dataSource, "5");

        assertThat(snapshots(jdbc, true)).isEqualTo(beforeContract);
        assertThat(snapshots(jdbc, true)).containsAll(original);
        assertContractSchema(jdbc);
        assertThat(jdbc.queryForObject("SELECT customer_id FROM orders", Long.class)).isEqualTo(orderedCustomer);
        assertThatThrownBy(() -> jdbc.update("UPDATE orders SET customer_id = -1"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO customers (first_name, last_name, address, phone)
                VALUES ('Ivan', 'Petrov', NULL, NULL)
                """))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO customers (first_name) VALUES ('Incomplete')"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(Flyway.configure().dataSource(dataSource).load().migrate().migrationsExecuted).isZero();
    }

    private static void seedNames(JdbcTemplate jdbc) {
        for (String name : List.of("Ivan Petrov", "Prince", "  Leading  spaces  ", "Trailing ", " ", "",
                "A  B", "Кирилл Иванов")) {
            insertLegacy(jdbc, name);
        }
        jdbc.update("""
                INSERT INTO customers (full_name, address, phone)
                VALUES ('Ivan Petrov', 'Other address', '+70000000000')
                """);
    }

    private static long insertLegacy(JdbcTemplate jdbc, String fullName) {
        return jdbc.queryForObject("""
                INSERT INTO customers (full_name, address, phone) VALUES (?, NULL, NULL) RETURNING id
                """, Long.class, fullName);
    }

    private static void assertParts(JdbcTemplate jdbc, long id, String first, String last, String full) {
        assertThat(jdbc.queryForMap("SELECT first_name, last_name, full_name FROM customers WHERE id = ?", id))
                .containsEntry("first_name", first).containsEntry("last_name", last).containsEntry("full_name", full);
    }

    private static void assertConflictingWritesAreRejected(JdbcTemplate jdbc, long id) {
        assertThatThrownBy(() -> jdbc.update("""
                UPDATE customers SET full_name = 'Contradictory Name', first_name = 'Different' WHERE id = ?
                """, id)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE customers SET last_name = NULL WHERE id = ?", id))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private static void assertContractSchema(JdbcTemplate jdbc) {
        assertThat(jdbc.queryForList("""
                SELECT column_name FROM information_schema.columns
                WHERE table_schema = 'public' AND table_name = 'customers'
                """, String.class)).contains("first_name", "last_name").doesNotContain("full_name");
        assertThat(jdbc.queryForList("""
                SELECT tgname FROM pg_trigger WHERE tgrelid = 'customers'::regclass AND NOT tgisinternal
                """, String.class)).doesNotContain("customer_names_dual_write");
    }

    private static List<CustomerSnapshot> snapshots(JdbcTemplate jdbc, boolean useParts) {
        String expression = useParts
                ? "first_name || CASE WHEN last_name = '' THEN '' ELSE ' ' || last_name END"
                : "full_name";
        return jdbc.query("SELECT id, " + expression + " AS name, address, phone FROM customers ORDER BY id",
                (row, index) -> new CustomerSnapshot(row.getLong("id"), row.getString("name"),
                        row.getString("address"), row.getString("phone")));
    }

    private static PGSimpleDataSource dataSource() {
        PGSimpleDataSource dataSource = new PGSimpleDataSource();
        dataSource.setUrl(POSTGRES.getJdbcUrl());
        dataSource.setUser(POSTGRES.getUsername());
        dataSource.setPassword(POSTGRES.getPassword());
        return dataSource;
    }

    private static void migrate(PGSimpleDataSource dataSource, String target) {
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").target(target).load().migrate();
    }

    private record CustomerSnapshot(long id, String name, String address, String phone) {
    }
}
