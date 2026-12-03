package ca.yorku.askdb.eval;

import ca.yorku.askdb.trace.CallTracer;
import com.fasterxml.jackson.databind.JsonNode;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Scope;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.time.Duration;
import java.util.Collection;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;

/** Owns the OTLP exporter for one Input of a persistent evaluation session (after the KUMA course sample). */
final class EvalTrace implements StepTrace {
    private static final String PREFIX = "Authorization=";

    private final CheckedExporter exporter;
    private final SdkTracerProvider provider;
    private final Tracer tracer;

    private EvalTrace(CheckedExporter exporter) {
        this.exporter = exporter;
        Resource resource = Resource.getDefault().merge(Resource.create(Attributes.of(
                AttributeKey.stringKey("service.name"), "askdb",
                AttributeKey.stringKey("service.version"), EvalSessionMain.VERSION)));
        provider = SdkTracerProvider.builder().setResource(resource)
                .addSpanProcessor(SimpleSpanProcessor.create(exporter)).build();
        tracer = provider.get("ca.yorku.askdb.eval");
    }

    static EvalTrace fromSettings(JsonNode settings) {
        String endpoint = settings.path("OTEL_EXPORTER_OTLP_TRACES_ENDPOINT").asText("");
        String protocol = settings.path("OTEL_EXPORTER_OTLP_TRACES_PROTOCOL").asText("");
        String headers = settings.path("OTEL_EXPORTER_OTLP_TRACES_HEADERS").asText("");
        if (endpoint.isEmpty() || !protocol.equals("http/protobuf") || !headers.startsWith(PREFIX + "Bearer ")) {
            throw new IllegalStateException("Expected the OTLP settings from the course runner");
        }
        SpanExporter delegate = OtlpHttpSpanExporter.builder()
                .setEndpoint(endpoint)
                .addHeader("Authorization", headers.substring(PREFIX.length()))
                .setTimeout(Duration.ofSeconds(3))
                .build();
        return new EvalTrace(new CheckedExporter(delegate));
    }

    @Override
    public CallTracer tracer() {
        return new OtelCallTracer(tracer);
    }

    @Override
    public <T> Callable<T> around(Callable<T> work) {
        return () -> {
            Span span = tracer.spanBuilder("invoke_agent askdb").startSpan();
            span.setAttribute("gen_ai.operation.name", "invoke_agent");
            try (Scope ignored = span.makeCurrent()) {
                T value = work.call();
                span.setStatus(StatusCode.OK);
                return value;
            } catch (Exception | Error e) {
                span.setStatus(StatusCode.ERROR);
                throw e;
            } finally {
                span.end();
            }
        };
    }

    @Override
    public boolean delivered() {
        boolean flushed = provider.forceFlush().join(4, TimeUnit.SECONDS).isSuccess();
        return flushed && !exporter.exports.isEmpty()
                && CompletableResultCode.ofAll(exporter.exports).join(4, TimeUnit.SECONDS).isSuccess();
    }

    @Override
    public void close() {
        provider.close();
    }

    private static final class CheckedExporter implements SpanExporter {
        private final SpanExporter delegate;
        private final Collection<CompletableResultCode> exports = new ConcurrentLinkedQueue<>();

        CheckedExporter(SpanExporter delegate) {
            this.delegate = delegate;
        }

        @Override
        public CompletableResultCode export(Collection<SpanData> spans) {
            CompletableResultCode result = delegate.export(spans);
            exports.add(result);
            return result;
        }

        @Override
        public CompletableResultCode flush() {
            return delegate.flush();
        }

        @Override
        public CompletableResultCode shutdown() {
            return delegate.shutdown();
        }
    }
}
