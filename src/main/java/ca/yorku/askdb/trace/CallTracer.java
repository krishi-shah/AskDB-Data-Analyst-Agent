package ca.yorku.askdb.trace;

/**
 * Records model and tool calls for an outside observer, such as the KUMA evaluation Trace.
 * The core never depends on a tracing library; {@link #NONE} is used by the GUI and CLI.
 */
public interface CallTracer {
    CallTracer NONE = new CallTracer() {
    };

    /** input is serialized as JSON, normally the list of chat messages. */
    default Call startModel(String model, Object input) {
        return Call.NONE;
    }

    /** arguments are the validated tool arguments, serialized as JSON. */
    default Call startTool(String name, Object arguments) {
        return Call.NONE;
    }

    /** One traced call. Call {@link #end} exactly once. */
    interface Call {
        Call NONE = new Call() {
        };

        default void usage(String provider, int inputTokens, int outputTokens) {
        }

        /** error is empty when the call succeeded; output may be null when it threw. */
        default void end(Object output, String error) {
        }
    }
}
