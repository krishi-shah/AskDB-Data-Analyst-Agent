package ca.yorku.askdb.eval;

import ca.yorku.askdb.trace.CallTracer;
import java.util.concurrent.Callable;

/** The Trace owned by one evaluation Input. */
public interface StepTrace extends AutoCloseable {
    /** Used when the runner gives no usable export settings, and by tests. */
    StepTrace NONE = new StepTrace() {
        @Override
        public CallTracer tracer() {
            return CallTracer.NONE;
        }

        @Override
        public <T> Callable<T> around(Callable<T> work) {
            return work;
        }

        @Override
        public boolean delivered() {
            return false;
        }

        @Override
        public void close() {
        }
    };

    CallTracer tracer();

    /** Wraps the Input's work so model and tool spans nest under one agent span, on any thread. */
    <T> Callable<T> around(Callable<T> work);

    /** Flushes and reports whether every span batch was actually accepted by the receiver. */
    boolean delivered();

    @Override
    void close();
}
