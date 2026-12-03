package ca.yorku.askdb.agent.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ca.yorku.askdb.RecordingTracer;
import ca.yorku.askdb.app.Session;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Argument checking, coercion, failure wrapping and tracing, using fake tools (no dataset needed). */
class ToolRegistryTest {
    private final ToolRegistry registry = new ToolRegistry();
    private final RecordingTracer tracer = new RecordingTracer();
    private Map<String, Object> received;

    /** Echoes its arguments; throws when asked to. */
    private final class Echo implements Tool {
        @Override
        public String name() {
            return "echo";
        }

        @Override
        public String description() {
            return "echo";
        }

        @Override
        public Map<String, Param> parameters() {
            Map<String, Param> p = new LinkedHashMap<>();
            p.put("text", new Param("string", true, "what to echo"));
            p.put("n", new Param("integer", false, "repeat count"));
            p.put("tags", new Param("list", false, "labels"));
            return p;
        }

        @Override
        public ToolResult execute(Map<String, Object> args, Session session) {
            received = args;
            if ("boom".equals(args.get("text"))) {
                throw new IllegalStateException("exploded");
            }
            return ToolResult.success("said " + args.get("text"), args);
        }
    }

    @BeforeEach
    void setUp() {
        registry.register(new Echo());
        registry.setTracer(tracer);
    }

    @Test
    void unknownToolListsTheAvailableOnes() {
        ToolResult r = registry.execute("delete_everything", Map.of(), null);
        assertFalse(r.ok());
        assertTrue(r.error().contains("Available tools: echo"), r.error());
    }

    @Test
    void missingRequiredArgumentIsRejected() {
        ToolResult r = registry.execute("echo", Map.of("text", ""), null);
        assertEquals("echo needs the argument 'text'.", r.error());
    }

    @Test
    void unknownArgumentsAreRejectedInSortedOrder() {
        ToolResult r = registry.execute("echo", Map.of("text", "hi", "zeta", 1, "alpha", 2), null);
        assertEquals("Unknown argument(s) for echo: alpha, zeta.", r.error());
    }

    @Test
    void wrongArgumentTypesAreRejected() {
        assertEquals("Argument 'n' of echo must be a integer.",
                registry.execute("echo", Map.of("text", "hi", "n", "three"), null).error());
        assertFalse(registry.execute("echo", Map.of("text", 5), null).ok());
        assertFalse(registry.execute("echo", Map.of("text", "hi", "tags", "a,b"), null).ok());
    }

    @Test
    void numericStringIsCoercedToInteger() {
        assertTrue(registry.execute("echo", Map.of("text", "hi", "n", " 3 "), null).ok());
        assertEquals(3, received.get("n"));
    }

    @Test
    void nullArgumentsAreTreatedAsEmpty() {
        assertEquals("echo needs the argument 'text'.", registry.execute("echo", null, null).error());
    }

    @Test
    void toolExceptionBecomesAFailureResult() {
        ToolResult r = registry.execute("echo", Map.of("text", "boom"), null);
        assertFalse(r.ok());
        assertEquals("echo failed: exploded", r.error());
    }

    @Test
    void executedCallsAreTracedWithArgumentsAndResult() {
        registry.execute("echo", Map.of("text", "hi", "n", "2"), null);
        registry.execute("echo", Map.of("text", "boom"), null);
        assertEquals(List.of("tool:echo", "tool:echo"), tracer.kinds());
        RecordingTracer.Recorded first = tracer.calls.get(0);
        assertEquals(Map.of("text", "hi", "n", 2), first.input);
        assertEquals(Map.of("ok", true, "content", "said hi"), first.output);
        assertEquals("", first.error);
        assertEquals("echo failed: exploded", tracer.calls.get(1).error);
        assertTrue(tracer.calls.stream().allMatch(c -> c.ended));
    }

    @Test
    void rejectedCallsAreNotTracedAsExecutions() {
        registry.execute("echo", Map.of(), null);
        registry.execute("nope", Map.of(), null);
        assertTrue(tracer.calls.isEmpty());
    }

    @Test
    void specsDescribeArgumentsAndCanExcludeTools() {
        Map<String, Object> spec = registry.specs(List.of()).get(0);
        assertEquals("echo", spec.get("name"));
        assertEquals("integer, optional: repeat count", ((Map<?, ?>) spec.get("args")).get("n"));
        assertTrue(registry.specs(List.of("echo")).isEmpty());
    }

    @Test
    void intArgClampsAndTreatsZeroAsDefault() {
        assertEquals(5, Tool.intArg(Map.of("k", 0), "k", 5, 1, 10));
        assertEquals(10, Tool.intArg(Map.of("k", 99), "k", 5, 1, 10));
        assertEquals(1, Tool.intArg(Map.of("k", -4), "k", 5, 1, 10));
        assertEquals(5, Tool.intArg(Map.of(), "k", 5, 1, 10));
    }
}
