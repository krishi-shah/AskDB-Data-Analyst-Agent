# EECS 3311 Course Project — AskDB

AskDB is a natural-language data analyst written in Java. You import a SQLite database or CSV files, ask a question in plain English, and the agent plans a read-only query, checks it, runs it, and shows the SQL, the result, a chart, and a short summary whose numbers are checked against that result.

AskDB has a desktop GUI (Swing) and a command line (`askdb`, built with picocli). Both call the same `AskDBFacade`, so every feature works the same way in both.

- **Stage 1 design report:** [docs/Stage1_Design_Report.md](docs/Stage1_Design_Report.md)
- **Stage 2 implementation report:** [stage2-report.pdf](stage2-report.pdf) (source: [docs/stage2-report.md](docs/stage2-report.md))
- **Stage 3 testing and validation report:** [docs/stage3-report.md](docs/stage3-report.md)
- **Demonstration videos:** [GUI](https://youtu.be/hMOAN1x-iRY) and [CLI](https://youtu.be/M46PbsiOOHM). Section 7 of the report links each feature's segment.

**Team:** Krishi Rajeshkumar Shah (220968905)

## Prerequisites

- **Java 21 (JDK).** Any JDK 21 works, for example [Eclipse Temurin 21](https://adoptium.net/temurin/releases/?version=21). Maven is not needed: the Maven wrapper (`mvnw.cmd` / `mvnw`) downloads it on first use.
- **Ollama**, from [ollama.com/download](https://ollama.com/download). This is the free local model server. Once it is installed, pull the default model:

  ```
  ollama pull qwen2.5-coder:7b
  ```

  On a computer with less than 8 GB of memory, `qwen2.5-coder:3b` is smaller and faster. Set `OLLAMA_MODEL=qwen2.5-coder:3b` in `.env` to use it. In testing, the 3B model did not ask clarifying questions; it chose a meaning and answered.
- **Optional:** `ollama pull nomic-embed-text` gives semantic schema search. Without it, AskDB uses a built-in offline embedder (hashed words and character trigrams), and keyword search if that fails.

No paid service or credit card is needed. Cloud models are optional.

## Build

From the project folder:

```
mvnw.cmd -q package             # Windows
./mvnw -q package               # macOS / Linux
```

This compiles the code, runs the checks, and writes `target/askdb.jar` (one jar with all libraries). Add `-DskipTests` to skip the checks.

## Configuration

Copy the template and edit the copy:

```
copy .env.example .env          # Windows
cp .env.example .env            # macOS / Linux
```

`.env` is read from the folder AskDB is started from. It is listed in `.gitignore` and must never be committed. The settings are:

| Setting | Meaning |
|---|---|
| `OLLAMA_URL`, `OLLAMA_MODEL` | Local model server and model (default `qwen2.5-coder:7b`) |
| `GEMINI_API_KEY`, `GEMINI_MODEL` | Optional free-tier fast model. Leave the placeholder to skip it. |
| `GROQ_API_KEY`, `GROQ_MODEL` | Optional free-tier strong model. Leave the placeholder to skip it. |
| `ASKDB_POLICY` | `local_only` (default), `cheap_first`, or `strong_only` |
| `ASKDB_HOME` | Folder for history, saved questions, descriptions, and usage. Default `~/.askdb` |

Without cloud keys, every policy uses the local model. Local Only never sends data off the computer.

## Launch

The Ollama app must be running.

- **GUI:** `askdb-gui.cmd` on Windows, or `java -cp target/askdb.jar ca.yorku.askdb.presentation.gui.MainWindow` (also `askdb gui`)
- **CLI:** `askdb.cmd --help` on Windows, or `java -jar target/askdb.jar --help`

The examples below write `askdb`; on Windows that is `askdb.cmd` (or just `askdb` from the project folder).

## Sample data

`data/sample_store.db` is a synthetic store with `customers`, `products`, `orders`, and `order_items` covering 2024 and 2025. `data/csv/customers.csv` and `data/csv/orders.csv` contain the same data as CSV. All names and numbers were generated from a fixed seed by a script that is kept in the project history (commit `00c21a3`). No real people or companies are included.

`data/task.txt` is a one-line sample question for file-based CLI runs (Stage 3 / batch use).

## File or stdin input (CLI)

The agent can take a task from a file or from standard input instead of a quoted argument. Import a dataset first, then:

```
java -jar target/askdb.jar import data/sample_store.db
java -jar target/askdb.jar ask --input data/task.txt
java -jar target/askdb.jar ask --input - < data/task.txt
```

Short form: `askdb ask -i data/task.txt`. When `--input` is used, clarification is non-interactive so a batch run does not wait for a console.

## Examples (CLI)

```
askdb import data/sample_store.db                 # F01, F02: load read-only and describe the schema
askdb schema orders                               # F02: show one table
askdb describe orders.status "Order state: delivered, shipped or cancelled"   # F02: edit a description
askdb ask "Which product category had the highest revenue in 2025?" --chart   # F03, F08, F09
askdb ask -i data/task.txt                        # F03: same question from a file
askdb ask "now show it for every category in 2024" --continue                 # F10: follow-up
askdb ask "Who are our best customers?"           # F04: asks what "best" means
askdb ask "Delete all cancelled orders"           # F05: refused, data is read-only
askdb ask "Monthly revenue in 2025" --trace       # F06, F12: every model call and tool result
askdb sql "SELECT region, COUNT(*) FROM customers GROUP BY region" --chart bar  # F07: no model
askdb history                                     # F11
askdb save 3 "category revenue"                   # F11: name a history entry
askdb rerun "category revenue"                    # F11: rerun the stored SQL without the model
askdb config --policy cheap_first                 # F12: change routing (falls back to local without keys)
askdb usage                                       # F12: calls, tokens, latency, cost
askdb shell                                       # interactive session with follow-ups
```

Charts saved with `--chart` go to the `out/` folder. `--chart` alone keeps the recommended type; `--chart pie` (or `bar`, `line`, `scatter`, `table`) asks for one.

## Examples (GUI)

1. Click **Import data...** and choose `data/sample_store.db`. The Schema tab shows tables and descriptions; double-click a description to edit it.
2. On the **Ask** tab, type a question and press **Ask**. Agent steps appear live on the left. The answer, the verified badge, the chart, and the result table appear on the right.
3. Edit the SQL on the left and press **Run SQL** to run it without the model. Use the **Chart** list to change the chart type and **Save Image...** to export it.
4. If the question is ambiguous, a box shows the possible meanings. Click one, or type your own.
5. **New Conversation** clears the follow-up memory.
6. The **History** tab searches past questions. Use **Rerun SQL**, **Ask Again**, and **Save As...** there; double-click a saved question to run it.
7. **Settings** chooses the routing policy and whether sample rows may be sent to the model. The **Usage and Trace** tab shows calls, tokens, latency, cost, and the full step trace.

## Basic checks

```
mvnw.cmd test                   # Windows
./mvnw test                     # macOS / Linux
```

There are 229 JUnit 5 tests in 23 classes. They cover the SQL guard rules, query checks, data sources and the query executor, the tools and tool registry, the agent loop, the parser and memory, routing and the cloud adapters, storage, settings, and the KUMA evaluation protocol. Agent runs use a scripted `MockLLMProvider`, which lives in `src/test/java` only and is never part of the application. The test phase also writes a JaCoCo coverage report to `target/site/jacoco/index.html`. Section 3 of the Stage 3 report maps each test class to what it covers.

## Stage 3: KUMA evaluation

The evaluation files are in `kuma/`, adapted from the course template. `java -jar askdb.jar --eval-session` runs one AskDB session per KUMA Case. It reads one JSON line per Input on stdin and writes one JSON line per answer on stdout. It also exports the model and tool calls as OpenTelemetry spans (`ca.yorku.askdb.eval`).

Requirements: Docker Desktop running, Ollama running on the host with `qwen2.5-coder:7b` pulled, and Python 3 for the helper scripts. Run these commands in PowerShell from the project folder:

```
.\kuma\build.ps1                                  # mvnw package, copy the jar and sample data, docker build askdb-eval:course
.\kuma\preflight.ps1 -Suite suites\accuracy.json  # local self-check, no KUMA key; see kuma/suites/ for the other suites
python kuma\transcript.py kuma\suites\accuracy.json docs\kuma-results\after\transcript-accuracy.md
.\kuma\strategies.ps1                             # saves the strategy catalog (asks for the KUMA key)
.\kuma\evaluate.ps1 -MaxSteps 3 -Runs 8 -Completed 5   # official Cases (asks for the key once; uses credit);
                                                  # stops once 5 Cases reach report_ready, at most 8 attempts
python kuma\summarize_runs.py --outputs           # each official Case: steps, AskDB replies, SQL, Judge verdicts
python kuma\case_to_suite.py <run_id>             # turn a saved Case into kuma\suites\retest-<id>.json
python kuma\replay_host.py kuma\suites\retest-d9c607.json   # replay on the host with timed agent events
```

A Judge failure such as `ServiceBusyError` (SB001) leaves the Case without a report. `summarize_runs.py` prints its support ID, and the Case does not count towards the ten. Retests of the official Cases are local: `case_to_suite.py` replays the same Inputs through `preflight.ps1`, with no new credit.

The container reaches Ollama at `host.docker.internal:11434`. The image sets `ASKDB_POLICY=local_only`, `ASKDB_MAX_STEPS=5`, `ASKDB_MAX_REPAIRS=2`, `ASKDB_LLM_TIMEOUT_S=60`, and a 105-second answer deadline (`ASKDB_EVAL_DEADLINE_S`), which stays under the runner's 120-second limit.

The KUMA key is read with a hidden prompt and passed to Docker by name only. It is removed from the environment afterwards. Never put it in a file, the jar, or Git.

Results are written to `kuma/results/`, which Git ignores. Copies of the Cases, reports, and transcripts used in the report are kept in `docs/kuma-results/`. The behaviour requirements and tests are in [docs/stage3-behaviour-spec.md](docs/stage3-behaviour-spec.md).

## Project layout

Package `ca.yorku.askdb`, in `src/main/java/ca/yorku/askdb/`:

```
presentation/gui    Swing window, controller (SwingWorker), settings dialog, trace view
presentation/cli    picocli commands and the console progress printer
app                 AskDBFacade, Session, UsageTracker, SavedState
agent               orchestrator, planner, prompt builder, parser, memory, insight generator and verifier
agent/tools         search_schema, sample_rows, column_values, run_query, make_chart, ask_user
llm                 provider adapters (Ollama, Gemini, Groq), factory, router, routing policies
retrieval           embedding providers, schema index, schema describer
data                data sources (SQLite, CSV), factory, schema reader, query executor
safety              SQL rule decorators and validator
charts              chart products, factory, recommender, JFreeChart rendering
storage             history, saved questions, descriptions (application database)
config              settings from .env and the environment
trace               CallTracer, the tracing hook used by the model decorator and the tool registry
eval                KUMA evaluation entry point, OpenTelemetry spans, answer formatting
```
