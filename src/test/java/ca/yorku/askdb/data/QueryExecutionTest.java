package ca.yorku.askdb.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** DataSource.execute and QueryExecutor against the bundled sample database. */
class QueryExecutionTest {
    private DataSource source;

    @BeforeEach
    void open() {
        source = new DataSourceFactory(200).create(List.of(Path.of("data", "sample_store.db")));
        source.connect();
    }

    @AfterEach
    void close() {
        source.close();
    }

    @Test
    void rowLimitTruncatesAndFlagsTheResult() {
        QueryResult r = new QueryExecutor(10, 25).run("SELECT order_id FROM orders", source);
        assertEquals(25, r.rowCount());
        assertTrue(r.isTruncated());
    }

    @Test
    void resultExactlyAtTheLimitIsNotTruncated() {
        QueryResult r = new QueryExecutor(10, 4).run("SELECT DISTINCT region FROM customers", source);
        assertEquals(4, r.rowCount());
        assertFalse(r.isTruncated());
    }

    @Test
    void zeroMaxRowsMeansNoLimit() {
        QueryResult r = source.execute("SELECT order_id FROM orders", 10, 0);
        assertEquals(1200, r.rowCount());
        assertFalse(r.isTruncated());
    }

    @Test
    void integersAreNormalisedToLong() {
        QueryResult r = source.execute("SELECT COUNT(*) AS n FROM customers", 10, 10);
        assertInstanceOf(Long.class, r.getRows().get(0).get(0));
        assertEquals(120L, r.getRows().get(0).get(0));
    }

    @Test
    void unknownColumnGivesCleanQueryFailedMessage() {
        DatasetException.QueryFailed e = assertThrows(DatasetException.QueryFailed.class,
                () -> source.execute("SELECT revenue FROM orders", 10, 10));
        assertTrue(e.getMessage().contains("no such column: revenue"), e.getMessage());
        assertFalse(e.getMessage().startsWith("[SQLITE_"), e.getMessage());
    }

    @Test
    void longQueryIsCancelledAfterTheTimeout() {
        String endless = "WITH RECURSIVE n(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM n) "
                + "SELECT COUNT(*) FROM n";
        long start = System.nanoTime();
        assertThrows(DatasetException.QueryTimeout.class, () -> source.execute(endless, 0.3, 10));
        assertTrue((System.nanoTime() - start) / 1_000_000 < 5000, "timeout was not enforced promptly");
    }

    @Test
    void closedSourceRefusesQueries() {
        source.close();
        assertThrows(DatasetException.QueryFailed.class, () -> source.execute("SELECT 1", 1, 1));
    }

    @Test
    void listTablesHidesSqliteInternals() {
        assertEquals(List.of("customers", "order_items", "orders", "products"), source.listTables());
    }

    @Test
    void schemaReaderFindsKeysRowCountsAndForeignKeys() {
        SchemaInfo schema = new SchemaReader().read(source);
        TableInfo orders = schema.table("ORDERS");
        assertEquals(1200, orders.getRowCount());
        assertTrue(orders.column("order_id").isPrimaryKey());
        assertTrue(orders.column("customer_id").getReferences().contains("customers"));
        assertTrue(schema.toText().contains("order_items"));
    }

    @Test
    void previewTextShowsCountAndRemainder() {
        QueryResult r = source.execute("SELECT region FROM customers ORDER BY region", 10, 0);
        String text = r.previewText(2);
        assertTrue(text.startsWith("120 rows\nregion\n"));
        assertTrue(text.endsWith("... 118 more rows"));
    }

    @Test
    void formatPrintsNullAndPlainDecimals() {
        assertEquals("NULL", QueryResult.format(null));
        assertEquals("1000000.5", QueryResult.format(1_000_000.5));
        assertEquals("NaN", QueryResult.format(Double.NaN));
    }
}
