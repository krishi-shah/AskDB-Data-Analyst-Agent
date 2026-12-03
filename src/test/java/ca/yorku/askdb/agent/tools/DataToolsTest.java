package ca.yorku.askdb.agent.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ca.yorku.askdb.MockLLMProvider;
import ca.yorku.askdb.agent.ConversationMemory;
import ca.yorku.askdb.app.AskDBFacade;
import ca.yorku.askdb.app.Session;
import ca.yorku.askdb.config.Settings;
import ca.yorku.askdb.data.QueryExecutor;
import ca.yorku.askdb.data.QueryResult;
import ca.yorku.askdb.retrieval.LocalEmbeddingProvider;
import ca.yorku.askdb.retrieval.SchemaEntry;
import ca.yorku.askdb.retrieval.SchemaIndex;
import ca.yorku.askdb.safety.SqlValidator;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The real tools against the sample store, through the session the facade builds. */
class DataToolsTest {
    @TempDir
    Path home;

    private AskDBFacade facade;
    private Session session;
    private final QueryExecutor executor = new QueryExecutor(10, 1000);
    private boolean share = true;

    @BeforeEach
    void setUp() {
        Settings settings = new Settings();
        settings.home = home;
        facade = new AskDBFacade(settings, new MockLLMProvider(), new LocalEmbeddingProvider());
        facade.importDataset(List.of(Path.of("data", "sample_store.db")), false);
        session = facade.requireSession();
    }

    @AfterEach
    void tearDown() {
        facade.close();
    }

    private RunQueryTool runQuery() {
        return new RunQueryTool(new SqlValidator(1000), executor, () -> share);
    }

    @Test
    void runQueryReturnsRowsAndRemembersTheResult() {
        ToolResult r = runQuery().execute(Map.of("sql", "SELECT COUNT(*) AS n FROM orders;"), session);
        assertTrue(r.ok());
        QueryResult data = (QueryResult) r.data();
        assertEquals(1200L, data.getRows().get(0).get(0));
        assertEquals("SELECT COUNT(*) AS n FROM orders", data.getSql());
        assertEquals(data, session.getLastResult());
    }

    @Test
    void runQueryBlocksWritesBeforeTouchingTheData() {
        ToolResult r = runQuery().execute(Map.of("sql", "UPDATE orders SET total = 0"), session);
        assertFalse(r.ok());
        assertTrue(r.error().contains("safety guard (read_only)"), r.error());
        assertEquals(1200L, executor.run("SELECT COUNT(*) FROM orders WHERE total > 0",
                session.getDataSource()).getRows().get(0).get(0));
    }

    @Test
    void runQueryReportsSqliteErrorsForRepair() {
        ToolResult r = runQuery().execute(Map.of("sql", "SELECT revenue FROM orders"), session);
        assertFalse(r.ok());
        assertTrue(r.error().startsWith("SQLite error: no such column"), r.error());
    }

    @Test
    void runQueryExplainsAnEmptyResult() {
        ToolResult r = runQuery().execute(Map.of("sql", "SELECT * FROM orders WHERE order_date < '2000-01-01'"),
                session);
        assertTrue(r.ok());
        assertEquals("The query ran but returned 0 rows.", r.content());
    }

    @Test
    void runQueryAppliesTheRowLimit() {
        ToolResult r = new RunQueryTool(new SqlValidator(5), executor, () -> share)
                .execute(Map.of("sql", "SELECT order_id FROM orders"), session);
        assertEquals(5, ((QueryResult) r.data()).rowCount());
    }

    @Test
    void sampleRowsCapsAtTenAndChecksTheTable() {
        SampleRowsTool tool = new SampleRowsTool(executor, () -> share);
        assertEquals(10, ((QueryResult) tool.execute(Map.of("table", "orders", "n", 50), session).data()).rowCount());
        ToolResult missing = tool.execute(Map.of("table", "sales"), session);
        assertTrue(missing.error().contains("Tables: customers"), missing.error());
    }

    @Test
    void sharingOffBlocksBothValueTools() {
        share = false;
        assertFalse(new SampleRowsTool(executor, () -> share).execute(Map.of("table", "orders"), session).ok());
        assertFalse(new ColumnValuesTool(executor, () -> share)
                .execute(Map.of("table", "orders", "column", "status"), session).ok());
    }

    @Test
    void columnValuesCountsDistinctValues() {
        ToolResult r = new ColumnValuesTool(executor, () -> share)
                .execute(Map.of("table", "orders", "column", "status"), session);
        QueryResult data = (QueryResult) r.data();
        assertEquals(3, data.rowCount());
        long total = data.getRows().stream().mapToLong(row -> (Long) row.get(1)).sum();
        assertEquals(1200, total);
    }

    @Test
    void columnValuesListsRealColumnsWhenTheNameIsWrong() {
        ToolResult r = new ColumnValuesTool(executor, () -> share)
                .execute(Map.of("table", "orders", "column", "state"), session);
        assertTrue(r.error().contains("Columns: order_id, customer_id, order_date, status, total"), r.error());
    }

    @Test
    void searchSchemaFindsRelatedColumns() {
        ToolResult r = new SearchSchemaTool().execute(Map.of("query", "product category"), session);
        assertTrue(r.ok());
        @SuppressWarnings("unchecked")
        List<SchemaEntry> hits = (List<SchemaEntry>) r.data();
        assertEquals("products", hits.get(0).getTable());
    }

    @Test
    void searchSchemaWithoutIndexReturnsWholeSchema() {
        Session bare = new Session(session.getDataSource(), session.getSchema(), List.of("x"), null,
                new ConversationMemory(3));
        ToolResult r = new SearchSchemaTool().execute(Map.of("query", "anything"), bare);
        assertTrue(r.content().contains("order_items"));
    }

    @Test
    void indexSearchRanksTheOrdersTableForOrderWords() {
        SchemaIndex index = new SchemaIndex(new LocalEmbeddingProvider());
        index.build(session.getSchema());
        List<SchemaEntry> hits = index.search("order date", 3);
        assertNotNull(hits);
        assertTrue(hits.stream().anyMatch(h -> h.getTable().equals("orders")));
    }

    @Test
    void askUserNeedsTwoRealOptionsAndKeepsAtMostFour() {
        AskUserTool tool = new AskUserTool();
        assertFalse(tool.execute(Map.of("question", "Which?", "options", List.of("revenue", " ")), session).ok());
        ToolResult r = tool.execute(Map.of("question", " Best by? ", "options",
                List.of("revenue", "orders", "units", "margin", "returns")), session);
        ca.yorku.askdb.agent.ClarificationRequest request = (ca.yorku.askdb.agent.ClarificationRequest) r.data();
        assertEquals("Best by?", request.question());
        assertEquals(List.of("revenue", "orders", "units", "margin"), request.options());
    }
}
