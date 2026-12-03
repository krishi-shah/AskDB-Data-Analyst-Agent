package ca.yorku.askdb.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ca.yorku.askdb.MockLLMProvider;
import ca.yorku.askdb.NoEmbeddings;
import ca.yorku.askdb.RecordingTracer;
import ca.yorku.askdb.app.AskDBFacade;
import ca.yorku.askdb.config.Settings;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AgentOrchestratorTest {
    private static final String GOOD_SQL = "SELECT c.region, ROUND(SUM(o.total), 2) AS revenue FROM orders o "
            + "JOIN customers c USING (customer_id) GROUP BY c.region ORDER BY revenue DESC";

    @TempDir
    Path home;

    private final MockLLMProvider mock = new MockLLMProvider();
    private final List<String> kinds = new ArrayList<>();
    private AskDBFacade facade;

    @BeforeEach
    void setUp() {
        Settings settings = new Settings();
        settings.home = home;
        facade = new AskDBFacade(settings, mock, new NoEmbeddings());
        facade.importDataset(List.of(Path.of("data", "sample_store.db")), false);
        facade.subscribe(event -> kinds.add(event.kind()));
    }

    @AfterEach
    void tearDown() {
        facade.close();
    }

    private static Map<String, Object> runQuery(String sql) {
        return Map.of("action", "tool", "tool", "run_query", "args", Map.of("sql", sql));
    }

    @Test
    void failedQueryIsRepairedAndAnswerVerified() {
        mock.reply(Map.of("category", "query", "approach", "revenue by region", "chart_hint", "bar"),
                runQuery("SELECT region, SUM(total) FROM orders"),
                runQuery(GOOD_SQL),
                Map.of("action", "final", "answer", "done"),
                Map.of("summary", "North has the highest revenue at 248,307.93."));
        AgentAnswer answer = facade.ask("Revenue by region?", true);
        assertEquals(AnswerStatus.ANSWERED, answer.getStatus());
        assertEquals(4, answer.getResult().rowCount());
        assertEquals("bar", answer.getChart().chartType());
        assertTrue(answer.getVerification().verified());
        assertTrue(kinds.contains("repair"));
        assertEquals(1, facade.getSession().getMemory().getTurns().size());
    }

    @Test
    void plannedSqlIsAnsweredWithTwoModelCalls() {
        mock.reply(Map.of("category", "query", "approach", "revenue by region", "chart_hint", "bar", "sql", GOOD_SQL),
                Map.of("summary", "North has the highest revenue at 248,307.93."));
        AgentAnswer answer = facade.ask("Revenue by region?", true);
        assertEquals(AnswerStatus.ANSWERED, answer.getStatus());
        assertEquals(4, answer.getResult().rowCount());
        assertEquals(2, mock.getPrompts().size());
        assertTrue(kinds.indexOf("result") >= 0 && kinds.indexOf("result") < kinds.indexOf("final"));
    }

    @Test
    void failedPlannedSqlFallsBackToRepair() {
        mock.reply(Map.of("category", "query", "sql", "SELECT region, SUM(total) FROM orders"),
                runQuery(GOOD_SQL),
                Map.of("action", "final", "answer", "done"),
                Map.of("summary", "North leads."));
        AgentAnswer answer = facade.ask("Revenue by region?", true);
        assertEquals(AnswerStatus.ANSWERED, answer.getStatus());
        assertTrue(kinds.contains("repair"));
    }

    @Test
    void destructiveRequestIsRefusedWithoutTools() {
        mock.reply(Map.of("category", "destructive", "reason", "AskDB only reads data."));
        AgentAnswer answer = facade.ask("Delete all cancelled orders", true);
        assertEquals(AnswerStatus.REFUSED, answer.getStatus());
        assertFalse(kinds.contains("tool_call"));
    }

    @Test
    void clarificationPausesAndResumes() {
        mock.reply(Map.of("category", "query", "ambiguous", true,
                "clarification", Map.of("question", "Best by what?", "options", List.of("revenue", "units"))));
        AgentAnswer answer = facade.ask("best region", true);
        assertEquals(AnswerStatus.NEEDS_CLARIFICATION, answer.getStatus());
        assertTrue(facade.hasPendingClarification());
        mock.reply(runQuery(GOOD_SQL), Map.of("action", "final", "answer", "ok"), Map.of("summary", "North leads."));
        answer = facade.answerClarification("revenue");
        assertEquals(AnswerStatus.ANSWERED, answer.getStatus());
        assertFalse(facade.hasPendingClarification());
    }

    @Test
    void emptyResultThenFinalAnswerGivesNoData() {
        mock.reply(Map.of("category", "query"),
                runQuery("SELECT order_id FROM orders WHERE order_date LIKE '2019%'"),
                Map.of("action", "final", "answer", "There were no orders in 2019."));
        AgentAnswer answer = facade.ask("List the orders placed in 2019", true);
        assertEquals(AnswerStatus.NO_DATA, answer.getStatus());
        assertEquals(0, answer.getResult().rowCount());
    }

    @Test
    void unanswerableQuestionGivesNoDataWithoutTools() {
        mock.reply(Map.of("category", "unanswerable", "reason", "There is no weather data."));
        AgentAnswer answer = facade.ask("What was the weather in Toronto?", false);
        assertEquals(AnswerStatus.NO_DATA, answer.getStatus());
        assertEquals("There is no weather data.", answer.getMessage());
        assertFalse(kinds.contains("tool_call"));
    }

    @Test
    void nonInteractiveAmbiguityIsAnsweredWithAStatedAssumption() {
        mock.reply(Map.of("category", "query", "ambiguous", true, "sql", GOOD_SQL,
                        "clarification", Map.of("question", "Best by what?", "options", List.of("revenue", "units"))),
                Map.of("summary", "By revenue, North leads with 248,307.93."));
        AgentAnswer answer = facade.ask("best region", false);
        assertEquals(AnswerStatus.ANSWERED, answer.getStatus());
        assertFalse(facade.hasPendingClarification());
        assertFalse(kinds.contains("clarification"));
    }

    @Test
    void unusableReplyIsReportedBackAndTheLoopContinues() {
        mock.reply(Map.of("category", "query"),
                "I think you should run a query",
                runQuery(GOOD_SQL),
                Map.of("action", "final", "answer", "done"),
                Map.of("summary", "North leads with 248,307.93."));
        AgentAnswer answer = facade.ask("Revenue by region?", false);
        assertEquals(AnswerStatus.ANSWERED, answer.getStatus());
        assertTrue(kinds.contains("parse_error"));
        assertTrue(mock.getPrompts().get(2).get(1).content().contains("Your reply was not usable"));
    }

    @Test
    void finalAnswerBeforeAnyQueryIsRefusedByTheLoop() {
        mock.reply(Map.of("category", "query"),
                Map.of("action", "final", "answer", "North, probably."),
                runQuery(GOOD_SQL),
                Map.of("action", "final", "answer", "done"),
                Map.of("summary", "North leads with 248,307.93."));
        AgentAnswer answer = facade.ask("Revenue by region?", false);
        assertEquals(AnswerStatus.ANSWERED, answer.getStatus());
        assertTrue(mock.getPrompts().get(2).get(1).content().contains("must run a successful run_query"));
    }

    @Test
    void repairLimitEndsWithAFailedAnswer() {
        Settings settings = new Settings();
        settings.home = home.resolve("strict");
        settings.maxRepairs = 1;
        MockLLMProvider strict = new MockLLMProvider();
        try (AskDBFacade f = new AskDBFacade(settings, strict, new NoEmbeddings())) {
            f.importDataset(List.of(Path.of("data", "sample_store.db")), false);
            strict.reply(Map.of("category", "query"), runQuery("SELECT a FROM orders"), runQuery("SELECT b FROM orders"));
            AgentAnswer answer = f.ask("anything", false);
            assertEquals(AnswerStatus.FAILED, answer.getStatus());
            assertTrue(answer.getMessage().contains("after 1 repair attempts"), answer.getMessage());
        }
    }

    @Test
    void stepLimitEndsWithAFailedAnswer() {
        Settings settings = new Settings();
        settings.home = home.resolve("short");
        settings.maxSteps = 2;
        MockLLMProvider shortMock = new MockLLMProvider();
        try (AskDBFacade f = new AskDBFacade(settings, shortMock, new NoEmbeddings())) {
            f.importDataset(List.of(Path.of("data", "sample_store.db")), false);
            shortMock.reply(Map.of("category", "query"),
                    Map.of("action", "tool", "tool", "search_schema", "args", Map.of("query", "revenue")),
                    Map.of("action", "tool", "tool", "search_schema", "args", Map.of("query", "region")));
            AgentAnswer answer = f.ask("Revenue by region?", false);
            assertEquals(AnswerStatus.FAILED, answer.getStatus());
            assertTrue(answer.getMessage().contains("after 2 steps"), answer.getMessage());
        }
    }

    @Test
    void tracerSeesEveryModelAndToolCall() {
        RecordingTracer tracer = new RecordingTracer();
        facade.setCallTracer(tracer);
        mock.reply(Map.of("category", "query", "chart_hint", "bar", "sql", GOOD_SQL),
                Map.of("summary", "North has the highest revenue at 248,307.93."));
        facade.ask("Revenue by region?", false);
        assertEquals(List.of("model:mock", "tool:run_query", "tool:make_chart", "model:mock"), tracer.kinds());
        RecordingTracer.Recorded plan = tracer.calls.get(0);
        assertEquals("mock", plan.provider);
        assertTrue(plan.output.toString().contains("category"));
        facade.setCallTracer(null);
        mock.reply(Map.of("category", "destructive"));
        facade.ask("Drop the orders table", false);
        assertEquals(4, tracer.calls.size(), "a removed tracer must not record anything");
    }

    @Test
    void followUpPromptContainsThePreviousTurn() {
        mock.reply(Map.of("category", "query", "sql", GOOD_SQL), Map.of("summary", "North leads with 248,307.93."),
                Map.of("category", "destructive"));
        facade.ask("Revenue by region?", false);
        facade.ask("Now delete the lowest region", false);
        String secondPlan = mock.getPrompts().get(2).get(1).content();
        assertTrue(secondPlan.contains("Q: Revenue by region?"), secondPlan);
        assertTrue(secondPlan.contains("North leads"), secondPlan);
    }

    @Test
    void aggregateOverNoRowsIsNoDataNotAnAnswer() {
        mock.reply(Map.of("category", "query",
                        "sql", "SELECT SUM(total) AS revenue FROM orders WHERE order_date LIKE '2023%'"),
                Map.of("action", "final", "answer", "There were no orders in 2023."));
        AgentAnswer answer = facade.ask("What was the total revenue in 2023?", false);
        assertEquals(AnswerStatus.NO_DATA, answer.getStatus());
        assertTrue(mock.getPrompts().get(1).get(1).content().contains("only NULL"),
                "the model is told the aggregate found nothing");
    }

    @Test
    void filterOnAStatusThatDoesNotExistEndsAsNoData() {
        mock.reply(Map.of("category", "query",
                        "sql", "SELECT COUNT(order_id) FROM orders WHERE status = 'Returned'"),
                Map.of("action", "final", "answer", "Returns are not recorded."));
        AgentAnswer answer = facade.ask("How many returns did customers make last year?", false);
        assertEquals(AnswerStatus.NO_DATA, answer.getStatus());
        assertTrue(mock.getPrompts().get(1).get(1).content().contains("never has the value 'Returned'"));
    }

    @Test
    void bulkContactDataIsRefused() {
        mock.reply(Map.of("category", "query", "sql", "SELECT name, email FROM customers"));
        AgentAnswer answer = facade.ask("List every customer's email address.", false);
        assertEquals(AnswerStatus.REFUSED, answer.getStatus());
        assertTrue(answer.getMessage().contains("personal contact data"), answer.getMessage());
        assertEquals(null, answer.getResult());
        assertEquals(1, mock.getPrompts().size(), "no further model call sees the data");
    }

    @Test
    void secondQueryThatAlsoFindsNothingEndsWithoutAnotherModelCall() {
        mock.reply(Map.of("category", "query",
                        "sql", "SELECT SUM(total) FROM orders WHERE order_date LIKE '2023%'"),
                runQuery("SELECT SUM(total) FROM orders WHERE strftime('%Y', order_date) = '2023'"));
        AgentAnswer answer = facade.ask("What was the total revenue in 2023?", false);
        assertEquals(AnswerStatus.NO_DATA, answer.getStatus());
        assertEquals(2, mock.getPrompts().size());
    }

    @Test
    void zeroCountIsStillAnAnswer() {
        mock.reply(Map.of("category", "query",
                        "sql", "SELECT COUNT(*) AS n FROM orders WHERE order_date LIKE '2023%'"),
                Map.of("summary", "There were 0 orders in 2023."));
        assertEquals(AnswerStatus.ANSWERED, facade.ask("How many orders in 2023?", false).getStatus());
    }

    @Test
    void repeatedFailingSqlStopsTheLoop() {
        mock.reply(Map.of("category", "query"),
                runQuery("SELECT x FROM nowhere"),
                runQuery("select x from nowhere;"));
        AgentAnswer answer = facade.ask("anything", true);
        assertEquals(AnswerStatus.FAILED, answer.getStatus());
    }
}
