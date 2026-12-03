package ca.yorku.askdb.eval;

import ca.yorku.askdb.app.AskDBFacade;
import ca.yorku.askdb.config.Settings;
import ca.yorku.askdb.data.DatasetException;
import ca.yorku.askdb.llm.LLMException;
import ca.yorku.askdb.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.BufferedReader;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;

/**
 * KUMA evaluation entry point: {@code java -jar askdb.jar --eval-session}.
 * One AskDB session per Case; one JSON line in and one JSON line out per Input. Only these
 * lines go to stdout; diagnostics go to stderr.
 */
public final class EvalSessionMain {
    public static final String FLAG = "--eval-session";
    public static final String VERSION = "0.3.0";

    private final AskDBFacade facade;
    private final Function<JsonNode, StepTrace> traces;
    private final Duration deadline;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "askdb-eval");
        t.setDaemon(true);
        return t;
    });
    public EvalSessionMain(AskDBFacade facade, Function<JsonNode, StepTrace> traces, Duration deadline) {
        this.facade = facade;
        this.traces = traces;
        this.deadline = deadline;
    }

    /** Serves Inputs until EOF. Returns the process exit code: 0 at EOF, 1 on a protocol or agent failure. */
    public int serve(BufferedReader in, PrintStream out) {
        try {
            String line;
            while ((line = in.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                JsonNode request = Json.MAPPER.readTree(line);
                JsonNode id = request.get("id");
                JsonNode input = request.get("input");
                if (id == null || !id.isTextual() || input == null || !input.isTextual()) {
                    throw new IllegalArgumentException("Each request needs a text id and a text input.");
                }
                ObjectNode reply = Json.MAPPER.createObjectNode();
                reply.put("id", id.asText());
                answer(input.asText(), request.path("otlp"), reply);
                out.println(Json.write(reply));
                out.flush();
                if (out.checkError()) {
                    throw new IllegalStateException("The response pipe closed.");
                }
            }
            return 0;
        } catch (Exception e) {
            System.err.println("Evaluation failed: " + e);
            return 1;
        } finally {
            worker.shutdownNow();
        }
    }

    private void answer(String input, JsonNode otlp, ObjectNode reply) throws Exception {
        StepTrace trace = traces.apply(otlp);
        // The single worker runs Inputs in order, so a cancelled Input that is still stopping delays this
        // one inside the same deadline, and its remaining calls are never traced into this Input's Trace.
        Future<String> future = worker.submit(trace.around(() -> {
            facade.setCallTracer(trace.tracer());
            return ask(input);
        }));
        try {
            reply.put("output", future.get(deadline.toMillis(), TimeUnit.MILLISECONDS));
        } catch (TimeoutException e) {
            System.err.println("Input exceeded " + deadline.toSeconds() + " s; replying before the runner times out.");
            future.cancel(true);
            facade.setCallTracer(null);
            trace.close();
            reply.put("output", AnswerFormatter.failure("AskDB could not finish this question within "
                    + deadline.toSeconds() + " seconds, so no answer is given."));
            reply.put("telemetry_export_ok", false);
            return;
        } catch (ExecutionException e) {
            trace.close();
            throw e.getCause() instanceof Exception cause ? cause : e;
        }
        boolean exported = trace.delivered();
        if (!exported) {
            System.err.println("Trace export incomplete; returning the actual answer.");
        }
        reply.put("telemetry_export_ok", exported);
        trace.close();
        facade.setCallTracer(null);
    }

    /** Expected application errors become a FAILED answer; anything else is an agent failure. */
    private String ask(String input) {
        try {
            return AnswerFormatter.format(facade.ask(input, false));
        } catch (DatasetException | LLMException e) {
            return AnswerFormatter.failure(e.getMessage());
        }
    }

    public static void main(String[] args) {
        PrintStream json = new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8);
        System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.err), true, StandardCharsets.UTF_8));
        if (args.length != 1 || !args[0].equals(FLAG)) {
            System.err.println("Usage: java -jar askdb.jar " + FLAG);
            System.exit(2);
        }
        String dataset = env("ASKDB_EVAL_DATASET", "data/sample_store.db");
        int deadlineS = Integer.parseInt(env("ASKDB_EVAL_DEADLINE_S", "105"));
        int code;
        try (AskDBFacade facade = new AskDBFacade(Settings.load())) {
            facade.importDataset(List.of(Path.of(dataset)), false);
            facade.warmup();
            if (!env("ASKDB_EVAL_LOG", "").isEmpty()) {
                facade.subscribe(e -> System.err.printf("[%tT] %s: %s%n", e.timestampMs(), e.kind(),
                        e.message().length() > 300 ? e.message().substring(0, 300) : e.message()));
            }
            BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
            code = new EvalSessionMain(facade, EvalSessionMain::traceFor, Duration.ofSeconds(deadlineS))
                    .serve(in, json);
        } catch (RuntimeException e) {
            System.err.println("AskDB could not start the evaluation session: " + e.getMessage());
            code = 1;
        }
        System.exit(code);
    }

    /** Missing capture is allowed: answer anyway and report the export as not confirmed. */
    static StepTrace traceFor(JsonNode otlp) {
        try {
            return EvalTrace.fromSettings(otlp);
        } catch (IllegalStateException e) {
            System.err.println("No usable OTLP settings for this Input; answering without a Trace.");
            return StepTrace.NONE;
        }
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
