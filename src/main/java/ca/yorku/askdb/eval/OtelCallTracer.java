package ca.yorku.askdb.eval;

import ca.yorku.askdb.trace.CallTracer;
import ca.yorku.askdb.util.Json;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;

/**
 * Writes model and tool calls as OpenTelemetry GenAI spans. AskDB calls its models through its own
 * HTTP client, so no library instrumentation exists; these are the "missing-model supplement" spans
 * that the KUMA guide asks for, using only attributes the KUMA receiver keeps.
 */
final class OtelCallTracer implements CallTracer {
    private final Tracer tracer;

    OtelCallTracer(Tracer tracer) {
        this.tracer = tracer;
    }

    @Override
    public Call startModel(String model, Object input) {
        Span span = tracer.spanBuilder("chat " + model).setSpanKind(SpanKind.CLIENT).startSpan();
        span.setAttribute("gen_ai.operation.name", "chat");
        span.setAttribute("gen_ai.request.model", model);
        span.setAttribute("gen_ai.input.messages", Json.write(input));
        return new SpanCall(span, "gen_ai.output.messages");
    }

    @Override
    public Call startTool(String name, Object arguments) {
        Span span = tracer.spanBuilder("execute_tool " + name).setSpanKind(SpanKind.INTERNAL).startSpan();
        span.setAttribute("gen_ai.operation.name", "execute_tool");
        span.setAttribute("gen_ai.tool.name", name);
        span.setAttribute("gen_ai.tool.type", "function");
        span.setAttribute("gen_ai.tool.call.arguments", Json.write(arguments));
        return new SpanCall(span, "gen_ai.tool.call.result");
    }

    private record SpanCall(Span span, String outputKey) implements Call {
        @Override
        public void usage(String provider, int inputTokens, int outputTokens) {
            span.setAttribute("gen_ai.provider.name", provider);
            span.setAttribute("gen_ai.usage.input_tokens", inputTokens);
            span.setAttribute("gen_ai.usage.output_tokens", outputTokens);
        }

        @Override
        public void end(Object output, String error) {
            if (output != null) {
                span.setAttribute(outputKey, Json.write(output));
            }
            if (error == null || error.isEmpty()) {
                span.setStatus(StatusCode.OK);
            } else {
                span.setStatus(StatusCode.ERROR, error);
            }
            span.end();
        }
    }
}
