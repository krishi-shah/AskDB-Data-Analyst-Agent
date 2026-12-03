package ca.yorku.askdb.llm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ca.yorku.askdb.MockLLMProvider;
import ca.yorku.askdb.RecordingTracer;
import ca.yorku.askdb.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Routing policies, router fallback, cloud adapters (with a stubbed HTTP client) and the tracing decorator. */
class RoutingAndAdaptersTest {
    private static final List<ChatMessage> MESSAGES = List.of(ChatMessage.system("rules"), ChatMessage.user("q"),
            new ChatMessage("assistant", "earlier"));

    /** A named provider that can be told to fail. */
    private static final class Named extends MockLLMProvider {
        private final String tier;
        private LLMException failure;

        Named(String tier) {
            this.tier = tier;
            reply("{}", "{}", "{}");
        }

        @Override
        public String tier() {
            return tier;
        }

        @Override
        public String modelName() {
            return tier + "-model";
        }

        @Override
        public LLMResponse complete(List<ChatMessage> messages, int maxTokens) {
            if (failure != null) {
                throw failure;
            }
            return super.complete(messages, maxTokens);
        }
    }

    private static Map<String, LLMProvider> tiers(LLMProvider... providers) {
        Map<String, LLMProvider> map = new LinkedHashMap<>();
        for (LLMProvider p : providers) {
            map.put(p.tier(), p);
        }
        return map;
    }

    @Test
    void policiesAreFoundByNameAndUnknownNamesListTheChoices() {
        assertEquals("cheap_first", RoutingPolicy.byName("cheap_first").name());
        assertEquals("strong_only", RoutingPolicy.byName("strong_only").name());
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> RoutingPolicy.byName(null));
        assertTrue(e.getMessage().contains("local_only"));
    }

    @Test
    void localOnlyNeverListsCloudFallbacks() {
        Named local = new Named("local");
        Named strong = new Named("strong");
        RoutingPolicy p = new LocalOnlyPolicy();
        assertFalse(p.allowsCloud());
        assertEquals(List.of(local), p.fallbackOrder(tiers(local, strong)));
        assertSame(local, p.select("plan", 3, tiers(local, strong)));
    }

    @Test
    void strongOnlyFallsBackToLocalWithoutAKey() {
        Named local = new Named("local");
        assertSame(local, new StrongOnlyPolicy().select("plan", 1, tiers(local)));
        Named strong = new Named("strong");
        assertSame(strong, new StrongOnlyPolicy().select("plan", 1, tiers(local, strong)));
    }

    @Test
    void cheapFirstWithoutFastTierUsesStrongThenLocal() {
        Named local = new Named("local");
        Named strong = new Named("strong");
        assertSame(strong, new CheapFirstPolicy().select("plan", 1, tiers(local, strong)));
        assertSame(local, new CheapFirstPolicy().select("plan", 1, tiers(local)));
        Named fast = new Named("fast");
        assertEquals(List.of(fast, strong, local), new CheapFirstPolicy().fallbackOrder(tiers(local, strong, fast)));
    }

    @Test
    void routerFallsBackAndTellsTheListener() {
        Named fast = new Named("fast");
        fast.failure = new LLMException("fast is down");
        Named local = new Named("local");
        ModelRouter router = new ModelRouter(tiers(fast, local), new CheapFirstPolicy(), new long[0]);
        List<String> notes = new ArrayList<>();
        router.setListener((task, response, note) -> notes.add(task + "|" + (response == null) + "|" + note));

        router.complete(MESSAGES, "plan");

        assertEquals(List.of("plan|true|fast-model failed: fast is down", "plan|false|fallback from fast-model"), notes);
    }

    @Test
    void routerReportsTheLastErrorWhenEveryModelFails() {
        Named fast = new Named("fast");
        fast.failure = new LLMException("fast is down");
        Named local = new Named("local");
        local.failure = new LLMException.Timeout("no reply", null);
        ModelRouter router = new ModelRouter(tiers(fast, local), new CheapFirstPolicy(), new long[0]);
        LLMException e = assertThrows(LLMException.class, () -> router.complete(MESSAGES, "step"));
        assertTrue(e.getMessage().startsWith("No model could answer. Last error: no reply"), e.getMessage());
    }

    @Test
    void routerRequiresALocalProvider() {
        assertThrows(IllegalArgumentException.class, () -> new ModelRouter(tiers(new Named("fast"))));
    }

    @Test
    void groqPayloadAsksForJsonAndUsageIsRead() {
        List<Object> sent = new ArrayList<>();
        GroqClient client = new GroqClient("key", "gpt-test", 5) {
            @Override
            public JsonNode generate(Object payload) {
                sent.add(payload);
                return Json.MAPPER.valueToTree(Map.of(
                        "choices", List.of(Map.of("message", Map.of("content", "{\"ok\":1}"))),
                        "usage", Map.of("prompt_tokens", 12, "completion_tokens", 3)));
            }
        };
        LLMResponse r = new GroqAdapter(client).complete(MESSAGES, 64);
        JsonNode payload = Json.MAPPER.valueToTree(sent.get(0));
        assertEquals("json_object", payload.path("response_format").path("type").asText());
        assertEquals(64, payload.path("max_tokens").asInt());
        assertEquals("assistant", payload.path("messages").path(2).path("role").asText());
        assertEquals("{\"ok\":1}", r.text());
        assertEquals(12, r.inputTokens());
        assertEquals("groq", r.provider());
    }

    @Test
    void groqWithoutAMessageIsAnError() {
        GroqClient client = new GroqClient("key", "m", 5) {
            @Override
            public JsonNode generate(Object payload) {
                return Json.MAPPER.valueToTree(Map.of("choices", List.of()));
            }
        };
        assertThrows(LLMException.class, () -> new GroqAdapter(client).complete(MESSAGES, 8));
    }

    @Test
    void geminiMovesSystemTextAndRenamesAssistantRole() {
        List<Object> sent = new ArrayList<>();
        GeminiClient client = new GeminiClient("key", "gemini-test", 5) {
            @Override
            public JsonNode generate(Object payload) {
                sent.add(payload);
                return Json.MAPPER.valueToTree(Map.of(
                        "candidates", List.of(Map.of("content", Map.of("parts",
                                List.of(Map.of("text", "{\"a\":"), Map.of("text", "1}"))))),
                        "usageMetadata", Map.of("promptTokenCount", 7, "candidatesTokenCount", 2)));
            }
        };
        LLMResponse r = new GeminiAdapter(client).complete(MESSAGES, 32);
        JsonNode payload = Json.MAPPER.valueToTree(sent.get(0));
        assertEquals("rules", payload.path("systemInstruction").path("parts").path(0).path("text").asText());
        assertEquals(2, payload.path("contents").size(), "the system message must not be sent as content");
        assertEquals("model", payload.path("contents").path(1).path("role").asText());
        assertEquals("{\"a\":1}", r.text());
        assertEquals(2, r.outputTokens());
    }

    @Test
    void geminiWithoutCandidatesIsAnError() {
        GeminiClient client = new GeminiClient("key", "m", 5) {
            @Override
            public JsonNode generate(Object payload) {
                return Json.MAPPER.valueToTree(Map.of("promptFeedback", Map.of("blockReason", "SAFETY")));
            }
        };
        assertThrows(LLMException.class, () -> new GeminiAdapter(client).complete(MESSAGES, 8));
    }

    @Test
    void tracingProviderRecordsSuccessAndFailureWithoutChangingBehaviour() {
        RecordingTracer tracer = new RecordingTracer();
        Named inner = new Named("local");
        TracingLLMProvider traced = new TracingLLMProvider(inner, () -> tracer);
        assertEquals("local-model", traced.modelName());
        assertEquals("local", traced.tier());
        assertFalse(traced.isCloud());

        assertEquals("{}", traced.complete(MESSAGES, 16).text());
        inner.failure = new LLMException.RateLimited("429");
        assertThrows(LLMException.RateLimited.class, () -> traced.complete(MESSAGES, 16));

        RecordingTracer.Recorded ok = tracer.calls.get(0);
        assertEquals(MESSAGES, ok.input);
        assertEquals(List.of(Map.of("role", "assistant", "content", "{}")), ok.output);
        assertEquals("", ok.error);
        assertEquals("mock", ok.provider);
        assertEquals("429", tracer.calls.get(1).error);
        assertEquals(null, tracer.calls.get(1).output);
    }
}
