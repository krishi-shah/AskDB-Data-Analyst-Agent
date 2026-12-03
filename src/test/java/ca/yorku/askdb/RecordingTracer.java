package ca.yorku.askdb;

import ca.yorku.askdb.trace.CallTracer;
import java.util.ArrayList;
import java.util.List;

/** Remembers every traced call so tests can check what an evaluator would see. Test code only. */
public class RecordingTracer implements CallTracer {
    public static final class Recorded implements Call {
        public final String kind;
        public final String name;
        public final Object input;
        public Object output;
        public String error;
        public String provider;
        public int inputTokens;
        public boolean ended;

        Recorded(String kind, String name, Object input) {
            this.kind = kind;
            this.name = name;
            this.input = input;
        }

        @Override
        public void usage(String provider, int inputTokens, int outputTokens) {
            this.provider = provider;
            this.inputTokens = inputTokens;
        }

        @Override
        public void end(Object output, String error) {
            this.output = output;
            this.error = error;
            ended = true;
        }
    }

    public final List<Recorded> calls = new ArrayList<>();

    @Override
    public Call startModel(String model, Object input) {
        Recorded r = new Recorded("model", model, input);
        calls.add(r);
        return r;
    }

    @Override
    public Call startTool(String name, Object arguments) {
        Recorded r = new Recorded("tool", name, arguments);
        calls.add(r);
        return r;
    }

    public List<String> kinds() {
        return calls.stream().map(c -> c.kind + ":" + c.name).toList();
    }
}
