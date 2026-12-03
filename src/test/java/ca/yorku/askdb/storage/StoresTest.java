package ca.yorku.askdb.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ca.yorku.askdb.agent.AgentEvent;
import ca.yorku.askdb.app.UsageTracker;
import ca.yorku.askdb.data.DataSource;
import ca.yorku.askdb.data.DataSourceFactory;
import ca.yorku.askdb.data.SchemaInfo;
import ca.yorku.askdb.data.SchemaReader;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The application database stores (F11, F12) on a temporary SQLite file. */
class StoresTest {
    @TempDir
    Path home;

    private Connection conn;

    @BeforeEach
    void open() {
        conn = AppDatabase.connect(home.resolve("askdb.sqlite"));
    }

    @AfterEach
    void close() throws SQLException {
        conn.close();
    }

    private static HistoryEntry entry(String question, String sql) {
        return new HistoryEntry(null, "", "store.db", question, sql, "ANSWERED", 4, "summary of " + question, false);
    }

    @Test
    void historyReturnsNewestFirstWithGeneratedIds() {
        HistoryStore h = new HistoryStore(conn);
        long first = h.add(entry("revenue by region", "SELECT 1"));
        long second = h.add(entry("orders per month", "SELECT 2"));
        assertTrue(second > first);
        assertEquals(List.of("orders per month", "revenue by region"),
                h.recent(10).stream().map(HistoryEntry::question).toList());
        assertEquals(1, h.recent(1).size());
        assertEquals("SELECT 1", h.get(first).sql());
        assertNull(h.get(9999));
    }

    @Test
    void historySearchLooksAtQuestionSqlAndSummary() {
        HistoryStore h = new HistoryStore(conn);
        h.add(entry("revenue by region", "SELECT region FROM customers"));
        h.add(entry("top products", "SELECT name FROM products"));
        assertEquals(1, h.search("REGION", 10).size());
        assertEquals(1, h.search("FROM products", 10).size());
        assertEquals(1, h.search("summary of top", 10).size());
    }

    @Test
    void historySearchTreatsWildcardCharactersLiterally() {
        HistoryStore h = new HistoryStore(conn);
        h.add(entry("share of 100% orders", "SELECT 1"));
        h.add(entry("orders per month", "SELECT order_date FROM orders"));
        h.add(entry("order date range", "SELECT orderxdate"));
        assertEquals(List.of("share of 100% orders"),
                h.search("100%", 10).stream().map(HistoryEntry::question).toList());
        assertEquals(1, h.search("order_date", 10).size(), "'_' must not match any character");
    }

    @Test
    void savedQuestionWithTheSameNameIsReplaced() {
        SavedQuestionStore s = new SavedQuestionStore(conn);
        s.save(new SavedQuestion("weekly", "old question", "SELECT 1", "a.db", ""));
        s.save(new SavedQuestion("weekly", "new question", "SELECT 2", "a.db", ""));
        s.save(new SavedQuestion("alpha", "q", "SELECT 3", "a.db", ""));
        assertEquals(List.of("alpha", "weekly"), s.list().stream().map(SavedQuestion::name).toList());
        assertEquals("SELECT 2", s.get("weekly").sql());
        assertTrue(s.delete("weekly"));
        assertFalse(s.delete("weekly"));
        assertNull(s.get("weekly"));
    }

    @Test
    void analystEditsSurviveRegeneratedDescriptions() {
        DescriptionStore d = new DescriptionStore(conn);
        SchemaInfo schema = sampleSchema();
        schema.table("orders").setDescription("generated");
        schema.table("orders").column("total").setDescription("generated total");
        d.saveAll("k", schema);
        d.saveEdit("k", "orders.total", "Order value in CAD");

        schema.table("orders").column("total").setDescription("regenerated total");
        schema.table("orders").setDescription("regenerated");
        d.saveAll("k", schema);

        SchemaInfo fresh = sampleSchema();
        d.apply("k", fresh);
        assertEquals("Order value in CAD", fresh.table("orders").column("total").getDescription());
        assertEquals("regenerated", fresh.table("orders").getDescription());
        SchemaInfo other = sampleSchema();
        d.apply("another dataset", other);
        assertEquals("", other.table("orders").getDescription());
    }

    @Test
    void usageAggregatesCallsFailuresAndFallbacksPerModel() {
        UsageTracker u = new UsageTracker(conn);
        u.onEvent(call("plan", "qwen", 100, 20, 1500, 0.0, false));
        u.onEvent(call("step", "qwen", 50, 10, 500, 0.0, false));
        u.onEvent(call("plan", "gpt-oss", 80, 5, 300, 0.002, true));
        u.onEvent(new AgentEvent("llm_error", "qwen failed: timeout", 1, Map.of("task", "plan"), 0));
        u.onEvent(new AgentEvent("tool_call", "ignored", 1, Map.of(), 0));

        UsageTracker.UsageSummary s = u.summary("cheap_first");
        UsageTracker.ModelUsage qwen = s.models().stream().filter(m -> m.model().equals("qwen")).findFirst().get();
        assertEquals(2, qwen.calls());
        assertEquals(1, qwen.failures());
        assertEquals(1000.0, qwen.avgLatencyMs());
        assertEquals(3, s.totalCalls());
        assertEquals(265, s.totalTokens());
        assertEquals(0.002, s.totalCost(), 1e-9);
        assertEquals(1, s.models().stream().mapToInt(UsageTracker.ModelUsage::fallbacks).sum());

        u.reset();
        assertTrue(u.summary("x").models().isEmpty());
    }

    private static AgentEvent call(String task, String model, int in, int out, double ms, double cost,
                                   boolean fallback) {
        return new AgentEvent("llm_call", task, 1, Map.of("task", task, "provider", "p", "model", model,
                "input_tokens", in, "output_tokens", out, "latency_ms", ms, "cost_usd", cost, "fallback", fallback), 0);
    }

    private static SchemaInfo sampleSchema() {
        DataSource source = new DataSourceFactory(200).create(List.of(Path.of("data", "sample_store.db")));
        source.connect();
        try {
            return new SchemaReader().read(source);
        } finally {
            source.close();
        }
    }
}
