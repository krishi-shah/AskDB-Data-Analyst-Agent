package ca.yorku.askdb.agent.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ca.yorku.askdb.MockLLMProvider;
import ca.yorku.askdb.app.AskDBFacade;
import ca.yorku.askdb.app.Session;
import ca.yorku.askdb.config.Settings;
import ca.yorku.askdb.data.QueryExecutor;
import ca.yorku.askdb.retrieval.LocalEmbeddingProvider;
import ca.yorku.askdb.safety.SqlValidator;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Regression tests for the wrong answers seen in the accuracy preflight suite (BT-02, BT-04, BT-07, BT-08). */
class QueryChecksTest {
    @TempDir
    Path home;

    private AskDBFacade facade;
    private Session session;
    private boolean share = true;
    private RunQueryTool tool;

    @BeforeEach
    void setUp() {
        Settings settings = new Settings();
        settings.home = home;
        facade = new AskDBFacade(settings, new MockLLMProvider(), new LocalEmbeddingProvider());
        facade.importDataset(List.of(Path.of("data", "sample_store.db")), false);
        session = facade.requireSession();
        tool = new RunQueryTool(new SqlValidator(1000), new QueryExecutor(10, 1000), () -> share);
    }

    @AfterEach
    void tearDown() {
        facade.close();
    }

    private ToolResult run(String sql) {
        return tool.execute(Map.of("sql", sql), session);
    }

    private static Object firstCell(ToolResult r) {
        return ((ca.yorku.askdb.data.QueryResult) r.data()).getRows().get(0).get(0);
    }

    @Test
    void queryThatIgnoresAStatusTheRequestNamesIsNotRun() {
        session.setRequest("And what was the average order total for those delivered North region orders in 2024?");
        ToolResult r = run("SELECT AVG(total) FROM orders JOIN customers ON orders.customer_id = customers.customer_id "
                + "WHERE region = 'North' AND order_date LIKE '2024%'");
        assertFalse(r.ok(), "KUMA Case 11 step 2 averaged every status");
        assertTrue(r.error().startsWith("Query not run: the question asks about 'delivered' (a value of "
                + "orders.status), but the SQL never uses orders.status."), r.error());
    }

    @Test
    void regionTheRequestNamesMustBeJoinedIn() {
        session.setRequest("How many orders came from the West region?");
        ToolResult r = run("SELECT COUNT(*) FROM orders");
        assertFalse(r.ok());
        assertTrue(r.error().contains("customers.region = 'West' (joining customers if needed)"), r.error());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT AVG(o.total) FROM orders o JOIN customers c USING (customer_id) "
                    + "WHERE c.region = 'North' AND o.status = 'delivered'",
            "SELECT status, COUNT(*) FROM orders o JOIN customers c USING (customer_id) WHERE c.region = 'North' "
                    + "GROUP BY status",
            "SELECT c.region, SUM(CASE WHEN o.status = 'delivered' THEN 1 ELSE 0 END) FROM orders o "
                    + "JOIN customers c USING (customer_id) GROUP BY c.region"})
    void queryThatUsesTheNamedColumnsRuns(String sql) {
        session.setRequest("Compare delivered orders in the North region.");
        ToolResult r = run(sql);
        assertTrue(r.ok(), r.error());
    }

    @Test
    void noRequestMeansNoMentionCheck() {
        session.setRequest("");
        assertTrue(run("SELECT COUNT(*) FROM orders").ok());
    }

    @Test
    void filterValueInTheWrongCaseIsCorrectedToTheStoredValue() {
        ToolResult r = run("SELECT COUNT(order_id) AS cancelled_orders FROM orders WHERE status = 'Cancelled';");
        assertTrue(r.ok(), r.error());
        assertEquals(120L, firstCell(r), "BT-02: 120 cancelled orders, not 0");
        assertTrue(r.content().startsWith("Matched 'Cancelled' to the stored orders.status value 'cancelled'."),
                r.content());
        assertEquals("SELECT COUNT(order_id) AS cancelled_orders FROM orders WHERE status = 'cancelled'",
                ((ca.yorku.askdb.data.QueryResult) r.data()).getSql(), "the SQL shown is the SQL that ran");
    }

    @Test
    void everyMiscasedFilterIsCorrectedThroughItsAlias() {
        ToolResult r = run("SELECT COUNT(*) FROM orders o JOIN customers c ON o.customer_id = c.customer_id "
                + "WHERE c.region = 'west' AND o.status <> 'CANCELLED'");
        assertTrue(r.ok(), r.error());
        assertEquals(223L, firstCell(r));
        assertTrue(r.content().contains("'west' to the stored customers.region value 'West'"), r.content());
        assertTrue(r.content().contains("'CANCELLED' to the stored orders.status value 'cancelled'"), r.content());
    }

    @Test
    void caseInsensitiveRateQueryNowRuns() {
        ToolResult r = run("SELECT c.region, SUM(CASE WHEN o.status = 'Cancelled' THEN 1 ELSE 0 END) * 1.0 / "
                + "COUNT(o.order_id) AS cancellation_rate FROM customers c JOIN orders o "
                + "ON c.customer_id = o.customer_id GROUP BY c.region ORDER BY cancellation_rate DESC LIMIT 1");
        assertTrue(r.ok(), r.error());
        assertEquals("West", firstCell(r), "BT-07");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT COUNT(*) FROM orders WHERE status = 'cancelled'",
            "SELECT COUNT(*) FROM customers WHERE region = 'Central'",
            "SELECT COUNT(*) FROM orders WHERE strftime('%Y', order_date) = '2025'",
            "SELECT COUNT(*) FROM orders WHERE order_date = '2024-01-05'",
            "SELECT name FROM customers WHERE name = 'O''Brien'"})
    void exactOrAbsentValuesAreLeftToTheQuery(String sql) {
        assertTrue(run(sql).ok(), sql);
    }

    @Test
    void categoryValueThatIsNeverStoredGivesNoRowsInsteadOfAFalseZero() {
        ToolResult r = run("SELECT COUNT(order_id) FROM orders WHERE strftime('%Y', order_date) = '2025' "
                + "AND status = 'Returned'");
        assertTrue(r.ok());
        assertTrue(((ca.yorku.askdb.data.QueryResult) r.data()).isEmpty());
        assertEquals("The query matched 0 rows: orders.status never has the value 'Returned' (stored values: "
                + "'cancelled', 'delivered', 'shipped'), so no rows can match. If no stored value means the same "
                + "thing, answer that the data does not record it.", r.content());
    }

    @Test
    void missingCategoryDoesNotListValuesWhenSharingIsOff() {
        share = false;
        ToolResult r = run("SELECT COUNT(*) FROM customers WHERE region = 'Central'");
        assertTrue(((ca.yorku.askdb.data.QueryResult) r.data()).isEmpty());
        assertFalse(r.content().contains("North"), r.content());
    }

    @Test
    void absentValueInAFreeTextColumnIsAnOrdinaryResult() {
        ToolResult r = run("SELECT COUNT(*) AS n FROM customers WHERE name = 'Nobody Here'");
        assertEquals(0L, ((ca.yorku.askdb.data.QueryResult) r.data()).getRows().get(0).get(0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"SELECT email FROM customers", "SELECT * FROM customers WHERE region = 'North'",
            "SELECT c.name, c.email AS contact FROM customers c LIMIT 3"})
    void contactDataForManyPeopleIsWithheld(String sql) {
        ToolResult r = run(sql);
        assertFalse(r.ok());
        assertTrue(r.error().startsWith(RunQueryTool.PRIVACY_REFUSAL), r.error());
        assertFalse(r.error().contains("@"), "no email may reach the model");
        assertEquals(null, session.getLastResult());
    }

    @ParameterizedTest
    @ValueSource(strings = {"SELECT email FROM customers WHERE customer_id = 21",
            "SELECT COUNT(email) AS n FROM customers", "SELECT name, region FROM customers LIMIT 5"})
    void singleRecordsCountsAndNamesAreAllowed(String sql) {
        assertTrue(run(sql).ok(), sql);
    }

    @Test
    void summingAParentColumnAcrossItsDetailRowsIsRejected() {
        ToolResult r = run("SELECT p.category, SUM(o.total) AS total_revenue FROM orders o "
                + "JOIN order_items oi ON o.order_id = oi.order_id JOIN products p ON oi.product_id = p.product_id "
                + "GROUP BY p.category ORDER BY total_revenue DESC LIMIT 1");
        assertFalse(r.ok());
        assertTrue(r.error().startsWith("Query not run: SUM(o.total) is inflated: orders is joined to its detail table "
                + "order_items"), r.error());
    }

    @Test
    void countingParentRowsAcrossTheJoinIsRejected() {
        ToolResult r = run("SELECT COUNT(o.order_id) AS order_count, SUM(oi.quantity * oi.unit_price) "
                + "FROM orders o JOIN order_items oi ON o.order_id = oi.order_id "
                + "WHERE strftime('%Y-%m', o.order_date) BETWEEN '2024-10' AND '2024-12'");
        assertFalse(r.ok());
        assertTrue(r.error().contains("COUNT(DISTINCT"), r.error());
    }

    @Test
    void unqualifiedParentColumnIsResolvedByName() {
        ToolResult r = run("SELECT AVG(total) FROM orders JOIN order_items USING (order_id)");
        assertFalse(r.ok());
        assertTrue(r.error().startsWith("Query not run: AVG(total) is inflated"), r.error());
    }

    @Test
    void fanOutIsFoundInTheOuterQueryAroundASubquery() {
        ToolResult r = run("SELECT COUNT(c.customer_id) AS customer_count FROM customers c JOIN orders o "
                + "ON c.customer_id = o.customer_id WHERE c.region = (SELECT region FROM customers c JOIN orders o "
                + "ON c.customer_id = o.customer_id GROUP BY c.region ORDER BY SUM(o.total) DESC LIMIT 1)");
        assertFalse(r.ok());
        assertTrue(r.error().startsWith("Query not run: COUNT(c.customer_id) is inflated: customers"), r.error());
    }

    @Test
    void fanOutIsFoundInsideASubquery() {
        ToolResult r = run("SELECT * FROM (SELECT SUM(o.total) AS t FROM orders o JOIN order_items i "
                + "ON i.order_id = o.order_id) x");
        assertFalse(r.ok());
        assertTrue(r.error().contains("SUM(o.total) is inflated"), r.error());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT COUNT(DISTINCT o.order_id) FROM orders o JOIN order_items oi ON o.order_id = oi.order_id",
            "SELECT p.category, SUM(oi.quantity * oi.unit_price) FROM order_items oi "
                    + "JOIN products p ON oi.product_id = p.product_id GROUP BY p.category",
            "SELECT c.region, SUM(o.total) FROM orders o JOIN customers c ON c.customer_id = o.customer_id "
                    + "GROUP BY c.region",
            "SELECT SUM(total) FROM orders",
            "SELECT o.order_id, o.total FROM orders o JOIN (SELECT order_id, COUNT(*) AS n FROM order_items "
                    + "GROUP BY order_id) x ON x.order_id = o.order_id"})
    void correctAggregationsArePassed(String sql) {
        assertTrue(run(sql).ok(), sql);
    }
}
