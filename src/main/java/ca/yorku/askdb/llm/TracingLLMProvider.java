package ca.yorku.askdb.llm;

import ca.yorku.askdb.trace.CallTracer;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** Decorator: reports every call of the wrapped provider to the current CallTracer. */
public class TracingLLMProvider implements LLMProvider {
    private final LLMProvider inner;
    private final Supplier<CallTracer> tracer;

    public TracingLLMProvider(LLMProvider inner, Supplier<CallTracer> tracer) {
        this.inner = inner;
        this.tracer = tracer;
    }

    @Override
    public LLMResponse complete(List<ChatMessage> messages, int maxTokens) {
        CallTracer.Call call = tracer.get().startModel(inner.modelName(), messages);
        LLMResponse response;
        try {
            response = inner.complete(messages, maxTokens);
        } catch (RuntimeException e) {
            call.end(null, e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            throw e;
        }
        call.usage(response.provider(), response.inputTokens(), response.outputTokens());
        call.end(List.of(Map.of("role", "assistant", "content", response.text())), "");
        return response;
    }

    @Override
    public String modelName() {
        return inner.modelName();
    }

    @Override
    public String tier() {
        return inner.tier();
    }

    @Override
    public boolean isCloud() {
        return inner.isCloud();
    }

    @Override
    public void warmup() {
        inner.warmup();
    }
}
