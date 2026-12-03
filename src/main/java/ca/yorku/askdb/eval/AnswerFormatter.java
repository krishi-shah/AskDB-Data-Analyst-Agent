package ca.yorku.askdb.eval;

import ca.yorku.askdb.agent.AgentAnswer;
import ca.yorku.askdb.agent.ClarificationRequest;
import ca.yorku.askdb.agent.VerificationReport;
import ca.yorku.askdb.data.QueryResult;

/** Turns an AgentAnswer into the plain text an evaluator reads; the same facts the CLI prints. */
public final class AnswerFormatter {
    static final int MAX_ROWS = 10;

    private AnswerFormatter() {
    }

    public static String format(AgentAnswer answer) {
        StringBuilder sb = new StringBuilder();
        sb.append("Status: ").append(answer.getStatus().name()).append('\n');
        if (answer.getInsight() != null) {
            sb.append("Answer: ").append(answer.getInsight().text().strip());
            VerificationReport report = answer.getVerification();
            if (report != null) {
                sb.append(report.verified() ? " [numbers verified against the result]"
                        : " [unverified numbers: " + String.join(", ", report.unverified()) + "]");
            }
            sb.append('\n');
        } else if (!answer.getMessage().isEmpty()) {
            sb.append("Answer: ").append(answer.getMessage().strip()).append('\n');
        }
        ClarificationRequest clarification = answer.getClarification();
        if (clarification != null) {
            sb.append("Options: ").append(String.join("; ", clarification.options())).append('\n');
        }
        if (!answer.getSql().isEmpty()) {
            sb.append("SQL: ").append(answer.getSql().strip()).append('\n');
        }
        QueryResult result = answer.getResult();
        if (result != null && !result.isEmpty()) {
            sb.append("Result: ").append(result.previewText(MAX_ROWS));
            if (result.isTruncated()) {
                sb.append("\n(row limit reached; the result is incomplete)");
            }
            sb.append('\n');
        }
        return sb.toString().strip();
    }

    public static String failure(String message) {
        return "Status: FAILED\nAnswer: " + message;
    }
}
