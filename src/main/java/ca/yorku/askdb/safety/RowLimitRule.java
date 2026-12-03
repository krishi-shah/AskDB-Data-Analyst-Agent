package ca.yorku.askdb.safety;

public class RowLimitRule extends SqlRuleDecorator {
    private final int maxRows;

    public RowLimitRule(SqlRule wrapped, int maxRows) {
        super(wrapped);
        this.maxRows = maxRows;
    }

    @Override
    public String name() {
        return "row_limit";
    }

    @Override
    protected ValidationResult apply(String sql) {
        // The newline ends a trailing "--" comment, which would otherwise swallow the closing parenthesis.
        return ValidationResult.passed("SELECT * FROM (" + sql + "\n) LIMIT " + maxRows);
    }
}
