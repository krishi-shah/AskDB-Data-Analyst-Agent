package ca.yorku.askdb.agent.tools;

import ca.yorku.askdb.app.Session;
import ca.yorku.askdb.data.DatasetException;
import ca.yorku.askdb.data.QueryExecutor;
import ca.yorku.askdb.data.QueryResult;
import ca.yorku.askdb.safety.SqlValidator;
import ca.yorku.askdb.safety.ValidationResult;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

public class RunQueryTool implements Tool {
    /** Starts the error of a query withheld for privacy; the agent refuses instead of repairing it. */
    public static final String PRIVACY_REFUSAL = "Not shown: this would reveal personal contact data in bulk.";

    private final SqlValidator validator;
    private final QueryExecutor executor;
    private final BooleanSupplier shareValues;

    public RunQueryTool(SqlValidator validator, QueryExecutor executor, BooleanSupplier shareValues) {
        this.validator = validator;
        this.executor = executor;
        this.shareValues = shareValues;
    }

    @Override
    public String name() {
        return "run_query";
    }

    @Override
    public String description() {
        return "Run one read-only SQLite SELECT statement and see the first rows of the result.";
    }

    @Override
    public Map<String, Param> parameters() {
        return Map.of("sql", new Param("string", true, "a single SELECT or WITH query"));
    }

    @Override
    public ToolResult execute(Map<String, Object> args, Session session) {
        String sql = ((String) args.get("sql")).strip();
        ValidationResult check = validator.validate(sql);
        if (!check.ok()) {
            return ToolResult.failure("Query rejected by the safety guard (" + check.rule() + "): " + check.reason());
        }
        String notes = "";
        if (session.getSchema() != null) {
            String problem = QueryChecks.fanOut(sql, session.getSchema());
            if (!problem.isEmpty()) {
                return ToolResult.failure("Query not run: " + problem);
            }
            QueryChecks.CaseFix fix = QueryChecks.fixFilterCase(sql, session.getSchema(), session.getDataSource(),
                    executor, shareValues.getAsBoolean());
            if (!fix.problem().isEmpty()) {
                return ToolResult.failure("Query not run: " + fix.problem());
            }
            if (!fix.notes().isEmpty()) {
                sql = fix.sql();
                check = validator.validate(sql);
                notes = String.join(" ", fix.notes()) + "\n";
            }
            String unused = QueryChecks.unusedMention(session.getRequest(), sql, session.getSchema(),
                    session.getDataSource(), executor);
            if (!unused.isEmpty()) {
                return ToolResult.failure("Query not run: " + unused);
            }
        }
        QueryResult raw;
        try {
            raw = executor.run(check.sql(), session.getDataSource());
        } catch (DatasetException.QueryFailed e) {
            return ToolResult.failure("SQLite error: " + e.getMessage());
        }
        String personal = QueryChecks.personalData(raw);
        if (!personal.isEmpty()) {
            return ToolResult.failure(PRIVACY_REFUSAL + " The result lists " + personal + " for "
                    + raw.rowCount() + (raw.isTruncated() ? "+" : "") + " records; AskDB only shows contact details "
                    + "for one specific record, or counts them.");
        }
        String missing = session.getSchema() == null ? "" : QueryChecks.missingCategory(sql, session.getSchema(),
                session.getDataSource(), executor, shareValues.getAsBoolean());
        QueryResult result = new QueryResult(raw.getColumns(), missing.isEmpty() ? raw.getRows() : List.of(),
                raw.isTruncated(), raw.getElapsedMs(), sql.replaceAll(";+\\s*$", "").strip());
        session.setLastResult(result);
        if (!missing.isEmpty()) {
            return ToolResult.success(notes + "The query matched 0 rows: " + missing, result);
        }
        if (result.isEmpty()) {
            return ToolResult.success(notes + "The query ran but returned 0 rows.", result);
        }
        return ToolResult.success(notes + result.previewText(10), result);
    }
}
