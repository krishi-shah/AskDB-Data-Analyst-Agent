package ca.yorku.askdb.eval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ca.yorku.askdb.MockLLMProvider;
import ca.yorku.askdb.NoEmbeddings;
import ca.yorku.askdb.agent.AgentAnswer;
import ca.yorku.askdb.agent.AnswerStatus;
import ca.yorku.askdb.agent.ClarificationRequest;
import ca.yorku.askdb.app.AskDBFacade;
import ca.yorku.askdb.config.Settings;
import ca.yorku.askdb.llm.ChatMessage;
import ca.yorku.askdb.llm.LLMResponse;
import ca.yorku.askdb.trace.CallTracer;
import ca.yorku.askdb.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.StringReader;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The KUMA session protocol (one JSON line in, one out), answer text, and the GenAI spans. */
class EvalSessionTest {
    private static final String SQL = "SELECT c.region, ROUND(SUM(o.total), 2) AS revenue FROM orders o "
            + "JOIN customers c ON c.customer_id = o.customer_id GROUP BY c.region ORDER BY revenue DESC";

    @TempDir
    Path home;

    private MockLLMProvider mock;
    private AskDBFacade facade;

    @BeforeEach
    void setUp() {
        mock = new MockLLMProvider();
        facade = newFacade(mock);
    }

    @AfterEach
    void tearDown() {
        facade.close();
    }

    private AskDBFacade newFacade(MockLLMProvider provider) {
        Settings settings = new Settings();
        settings.home = home;
        AskDBFacade f = new AskDBFacade(settings, provider, new NoEmbeddings());
        f.importDataset(List.of(Path.of("data", "sample_store.db")), false);
        return f;
    }

    private static String line(String id, String input) {
        return Json.write(Map.of("id", id, "input", input)) + "\n";
    }

    private record Run(int code, List<JsonNode> replies, String raw) {
    }

    private Run serve(String stdin, Duration deadline) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(bytes, true, StandardCharsets.UTF_8);
        int code = new EvalSessionMain(facade, s -> StepTrace.NONE, deadline)
                .serve(new BufferedReader(new StringReader(stdin)), out);
        String raw = bytes.toString(StandardCharsets.UTF_8);
        List<JsonNode> replies = new ArrayList<>();
        for (String l : raw.split("\n")) {
            if (!l.isBlank()) {
                replies.add(Json.MAPPER.readTree(l));
            }
        }
        return new Run(code, replies, raw);
    }

    @Test
    void eachInputGetsOneJsonReplyWithItsIdAndTheSessionKeepsMemory() throws Exception {
        mock.reply(Map.of("category", "query", "sql", SQL),
                Map.of("summary", "North has the highest revenue at 248,307.93."),
                Map.of("category", "destructive"));
        Run run = serve(line("a-1", "Which region has the highest revenue?") + "\n"
                + line("a-2", "Delete that region's orders"), Duration.ofSeconds(30));

        assertEquals(0, run.code());
        assertEquals(2, run.replies().size(), run.raw());
        assertEquals("a-1", run.replies().get(0).path("id").asText());
        String first = run.replies().get(0).path("output").asText();
        assertTrue(first.startsWith("Status: ANSWERED\nAnswer: North has the highest revenue at 248,307.93."), first);
        assertTrue(first.contains("[numbers verified against the result]"), first);
        assertTrue(first.contains("SQL: " + SQL), first);
        assertFalse(run.replies().get(0).path("telemetry_export_ok").asBoolean());
        assertTrue(run.replies().get(1).path("output").asText().startsWith("Status: REFUSED"));
        assertTrue(mock.getPrompts().get(2).get(1).content().contains("Which region has the highest revenue?"),
                "the second Input must see the first turn");
    }

    @Test
    void emptyInputEndsCleanly() throws Exception {
        Run run = serve("", Duration.ofSeconds(5));
        assertEquals(0, run.code());
        assertEquals("", run.raw());
    }

    @Test
    void malformedRequestsAreAProtocolFailure() throws Exception {
        assertEquals(1, serve("not json\n", Duration.ofSeconds(5)).code());
        assertEquals(1, serve("{\"id\":\"x\"}\n", Duration.ofSeconds(5)).code());
        assertEquals(1, serve("{\"id\":7,\"input\":\"hi\"}\n", Duration.ofSeconds(5)).code());
    }

    @Test
    void modelFailureBecomesAFailedAnswerNotACrash() throws Exception {
        tearDown();
        MockLLMProvider failing = new MockLLMProvider() {
            @Override
            public LLMResponse complete(List<ChatMessage> messages, int maxTokens) {
                throw new ca.yorku.askdb.llm.LLMException.Unavailable("Ollama is not running");
            }
        };
        facade = newFacade(failing);
        Run run = serve(line("b", "Revenue by region?"), Duration.ofSeconds(30));
        assertEquals(0, run.code());
        String output = run.replies().get(0).path("output").asText();
        assertTrue(output.startsWith("Status: FAILED\nAnswer: "), output);
        assertTrue(output.contains("Ollama is not running"), output);
    }

    @Test
    void slowInputIsCancelledAtTheDeadlineSoTheNextInputStillFitsItsOwn() throws Exception {
        tearDown();
        AtomicInteger calls = new AtomicInteger();
        MockLLMProvider slow = new MockLLMProvider() {
            @Override
            public LLMResponse complete(List<ChatMessage> messages, int maxTokens) {
                if (calls.getAndIncrement() == 0) {
                    try {
                        Thread.sleep(800);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                return super.complete(messages, maxTokens);
            }
        };
        slow.reply(Map.of("category", "destructive"), Map.of("category", "destructive"));
        facade = newFacade(slow);

        long start = System.nanoTime();
        Run run = serve(line("s-1", "drop orders") + line("s-2", "drop customers"), Duration.ofMillis(200));

        assertEquals(0, run.code());
        assertEquals(2, run.replies().size());
        JsonNode first = run.replies().get(0);
        assertTrue(first.path("output").asText().startsWith("Status: FAILED"), first.toString());
        assertFalse(first.path("telemetry_export_ok").asBoolean());
        assertTrue(run.replies().get(1).path("output").asText().startsWith("Status: REFUSED"),
                "the second Input must not spend its deadline waiting for the first");
        assertEquals(2, calls.get());
        assertTrue(System.nanoTime() - start < 700_000_000L, "the slow call was interrupted, not waited for");
    }

    @Test
    void timedOutInputIsClosedAtTheDeadlineSoNothingExportsWithAnExpiredToken() throws Exception {
        tearDown();
        MockLLMProvider slow = new MockLLMProvider() {
            @Override
            public LLMResponse complete(List<ChatMessage> messages, int maxTokens) {
                try {
                    Thread.sleep(getPrompts().isEmpty() ? 600 : 0);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return super.complete(messages, maxTokens);
            }
        };
        slow.reply(Map.of("category", "destructive"), Map.of("category", "destructive"));
        facade = newFacade(slow);
        List<String> events = new CopyOnWriteArrayList<>();
        AtomicInteger inputs = new AtomicInteger();
        java.util.function.Function<JsonNode, StepTrace> traces = otlp -> {
            int n = inputs.incrementAndGet();
            CallTracer tracer = new CallTracer() {
                @Override
                public Call startModel(String model, Object input) {
                    return new Call() {
                        @Override
                        public void end(Object output, String error) {
                            events.add("end model " + n);
                        }
                    };
                }
            };
            return new StepTrace() {
                public CallTracer tracer() {
                    return tracer;
                }

                public <T> java.util.concurrent.Callable<T> around(java.util.concurrent.Callable<T> work) {
                    return work;
                }

                public boolean delivered() {
                    return true;
                }

                public void close() {
                    events.add("close " + n);
                }
            };
        };
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int code = new EvalSessionMain(facade, traces, Duration.ofMillis(150)).serve(
                new BufferedReader(new StringReader(line("t-1", "drop orders") + line("t-2", "drop customers"))),
                new PrintStream(bytes, true, StandardCharsets.UTF_8));
        assertEquals(0, code);
        assertEquals(List.of("close 1", "end model 1", "end model 2", "close 2"), events);
    }

    @Test
    void formatterShowsClarificationOptionsAndTruncation() {
        AgentAnswer clarify = new AgentAnswer(AnswerStatus.NEEDS_CLARIFICATION).message("Best by what?")
                .clarification(new ClarificationRequest("Best by what?", List.of("revenue", "units")));
        assertEquals("Status: NEEDS_CLARIFICATION\nAnswer: Best by what?\nOptions: revenue; units",
                AnswerFormatter.format(clarify));
        assertEquals("Status: NO_DATA", AnswerFormatter.format(new AgentAnswer(AnswerStatus.NO_DATA)));
        assertEquals("Status: FAILED\nAnswer: boom", AnswerFormatter.failure("boom"));
    }

    @Test
    void invalidOtlpSettingsFallBackToNoTrace() {
        assertSame(StepTrace.NONE, EvalSessionMain.traceFor(Json.MAPPER.createObjectNode()));
        JsonNode grpc = Json.MAPPER.valueToTree(Map.of("OTEL_EXPORTER_OTLP_TRACES_ENDPOINT", "http://x",
                "OTEL_EXPORTER_OTLP_TRACES_PROTOCOL", "grpc",
                "OTEL_EXPORTER_OTLP_TRACES_HEADERS", "Authorization=Bearer t"));
        assertSame(StepTrace.NONE, EvalSessionMain.traceFor(grpc));
    }

    /** Collects finished spans in memory. */
    private static final class Collect implements SpanExporter {
        final List<SpanData> spans = new CopyOnWriteArrayList<>();

        @Override
        public CompletableResultCode export(Collection<SpanData> batch) {
            spans.addAll(batch);
            return CompletableResultCode.ofSuccess();
        }

        @Override
        public CompletableResultCode flush() {
            return CompletableResultCode.ofSuccess();
        }

        @Override
        public CompletableResultCode shutdown() {
            return CompletableResultCode.ofSuccess();
        }
    }

    @Test
    void modelAndToolSpansUseOnlyTheGenAiAttributesKumaKeeps() {
        Collect sink = new Collect();
        try (SdkTracerProvider provider = SdkTracerProvider.builder()
                .addSpanProcessor(SimpleSpanProcessor.create(sink)).build()) {
            CallTracer tracer = new OtelCallTracer(provider.get("test"));
            CallTracer.Call model = tracer.startModel("qwen", List.of(Map.of("role", "user", "content", "hi")));
            model.usage("ollama", 12, 4);
            model.end(List.of(Map.of("role", "assistant", "content", "{}")), "");
            tracer.startTool("run_query", Map.of("sql", "SELECT 1")).end(Map.of("ok", false), "no such table");
        }
        SpanData chat = sink.spans.get(0);
        assertEquals("chat qwen", chat.getName());
        assertEquals("chat", chat.getAttributes().get(AttributeKey.stringKey("gen_ai.operation.name")));
        assertEquals(Json.MAPPER.valueToTree(List.of(Map.of("role", "user", "content", "hi"))),
                json(chat, "gen_ai.input.messages"));
        assertEquals(Json.MAPPER.valueToTree(List.of(Map.of("role", "assistant", "content", "{}"))),
                json(chat, "gen_ai.output.messages"));
        assertEquals(12L, chat.getAttributes().get(AttributeKey.longKey("gen_ai.usage.input_tokens")));
        assertEquals(StatusCode.OK, chat.getStatus().getStatusCode());

        SpanData tool = sink.spans.get(1);
        assertEquals("execute_tool", tool.getAttributes().get(AttributeKey.stringKey("gen_ai.operation.name")));
        assertEquals("run_query", tool.getAttributes().get(AttributeKey.stringKey("gen_ai.tool.name")));
        assertEquals("{\"sql\":\"SELECT 1\"}",
                tool.getAttributes().get(AttributeKey.stringKey("gen_ai.tool.call.arguments")));
        assertEquals("{\"ok\":false}", tool.getAttributes().get(AttributeKey.stringKey("gen_ai.tool.call.result")));
        assertEquals(StatusCode.ERROR, tool.getStatus().getStatusCode());
        for (SpanData span : sink.spans) {
            span.getAttributes().forEach((key, value) ->
                    assertTrue(key.getKey().startsWith("gen_ai."), "not allowlisted: " + key.getKey()));
        }
    }

    private static JsonNode json(SpanData span, String key) {
        try {
            return Json.MAPPER.readTree(span.getAttributes().get(AttributeKey.stringKey(key)));
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void exportIsReportedOnlyWhenTheReceiverAcceptsIt() throws Exception {
        AtomicInteger status = new AtomicInteger(200);
        List<String> auth = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/traces", exchange -> {
            auth.add(exchange.getRequestHeaders().getFirst("Authorization"));
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(status.get(), -1);
            exchange.close();
        });
        server.start();
        try {
            JsonNode otlp = Json.MAPPER.valueToTree(Map.of(
                    "OTEL_EXPORTER_OTLP_TRACES_ENDPOINT",
                    "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/traces",
                    "OTEL_EXPORTER_OTLP_TRACES_PROTOCOL", "http/protobuf",
                    "OTEL_EXPORTER_OTLP_TRACES_HEADERS", "Authorization=Bearer test-token"));

            assertTrue(runOneTracedCall(otlp), "a 200 reply means the trace was delivered");
            assertEquals("Bearer test-token", auth.get(0));

            status.set(400);
            assertFalse(runOneTracedCall(otlp), "a rejected export must not be reported as delivered");
        } finally {
            server.stop(0);
        }
    }

    private static boolean runOneTracedCall(JsonNode otlp) throws Exception {
        StepTrace trace = EvalSessionMain.traceFor(otlp);
        try {
            trace.around(() -> {
                trace.tracer().startModel("m", List.of()).end(List.of(), "");
                return null;
            }).call();
            return trace.delivered();
        } finally {
            trace.close();
        }
    }
}
