package ca.yorku.askdb.agent.tools;

import ca.yorku.askdb.data.ColumnInfo;
import ca.yorku.askdb.data.DataSource;
import ca.yorku.askdb.data.DatasetException;
import ca.yorku.askdb.data.QueryExecutor;
import ca.yorku.askdb.data.QueryResult;
import ca.yorku.askdb.data.SchemaInfo;
import ca.yorku.askdb.data.TableInfo;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Catches queries that run but answer the wrong thing, before they run. Each check returns a message for
 * the repair prompt, or an empty string. Both are deliberately narrow so a correct query is never blocked.
 */
final class QueryChecks {
    private static final String KEYWORDS = "ON|USING|WHERE|JOIN|LEFT|RIGHT|INNER|OUTER|CROSS|FULL|NATURAL|GROUP"
            + "|ORDER|LIMIT|HAVING|UNION|EXCEPT|INTERSECT|WINDOW";
    private static final Pattern TABLE_REF = Pattern.compile("\\b(?:FROM|JOIN)\\s+\"?(\\w+)\"?"
            + "(?:\\s+(?:AS\\s+)?(?!(?:" + KEYWORDS + ")\\b)(\\w+))?", Pattern.CASE_INSENSITIVE);
    private static final Pattern SUBQUERY = Pattern.compile("\\(\\s*(SELECT|WITH)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern AGGREGATE = Pattern.compile(
            "\\b(SUM|AVG|COUNT)\\s*\\(\\s*(?:(\\w+)\\.)?(\\w+)\\s*\\)", Pattern.CASE_INSENSITIVE);
    private static final Pattern TEXT_FILTER = Pattern.compile(
            "(?:\\b(\\w+)\\.)?\\b(\\w+)\\s*(=|<>|!=)\\s*'((?:[^']|'')*)'");
    private static final int MAX_CATEGORIES = 20;
    private static final Pattern CONTACT_COLUMN = Pattern.compile(
            "e_?mail|phone|mobile|address|postal|password|ssn|sin_number", Pattern.CASE_INSENSITIVE);
    private static final Pattern EMAIL = Pattern.compile("[^@\\s]+@[^@\\s]+\\.\\w+");

    private QueryChecks() {
    }

    /** Alias (or table name), lower case, to the schema's table for every FROM and JOIN. */
    static Map<String, TableInfo> tables(String sql, SchemaInfo schema) {
        Map<String, TableInfo> found = new LinkedHashMap<>();
        Matcher m = TABLE_REF.matcher(sql);
        while (m.find()) {
            TableInfo table = schema.table(m.group(1));
            if (table == null) {
                continue;
            }
            found.put(table.getName().toLowerCase(Locale.ROOT), table);
            String alias = m.group(2);
            if (alias != null) {
                found.put(alias.toLowerCase(Locale.ROOT), table);
            }
        }
        return found;
    }

    private static List<TableInfo> owners(String qualifier, String column, Map<String, TableInfo> tables) {
        if (qualifier != null) {
            TableInfo t = tables.get(qualifier.toLowerCase(Locale.ROOT));
            return t != null && t.column(column) != null ? List.of(t) : List.of();
        }
        List<TableInfo> result = new ArrayList<>();
        for (TableInfo t : tables.values()) {
            if (t.column(column) != null && !result.contains(t)) {
                result.add(t);
            }
        }
        return result;
    }

    /**
     * Joining a table to its detail rows repeats each parent row once per detail row, so SUM, AVG and
     * COUNT over a parent column are inflated. Each query level is checked on its own, because a subquery
     * that aggregates the detail rows first is the correct way to combine them.
     */
    static String fanOut(String sql, SchemaInfo schema) {
        List<String> subqueries = new ArrayList<>();
        String outer = splitSubqueries(sql, subqueries);
        String problem = fanOutAtOneLevel(outer, schema);
        for (int i = 0; i < subqueries.size() && problem.isEmpty(); i++) {
            problem = fanOut(subqueries.get(i), schema);
        }
        return problem;
    }

    /** Replaces each top-level "(SELECT ...)" with "()" and collects the bodies. */
    static String splitSubqueries(String sql, List<String> bodies) {
        StringBuilder outer = new StringBuilder();
        int i = 0;
        while (i < sql.length()) {
            Matcher m = SUBQUERY.matcher(sql);
            if (sql.charAt(i) == '(' && m.find(i) && m.start() == i) {
                int depth = 0;
                int j = i;
                for (; j < sql.length(); j++) {
                    char c = sql.charAt(j);
                    depth += c == '(' ? 1 : c == ')' ? -1 : 0;
                    if (depth == 0) {
                        break;
                    }
                }
                bodies.add(sql.substring(i + 1, Math.min(j, sql.length())));
                outer.append("()");
                i = j + 1;
            } else {
                outer.append(sql.charAt(i++));
            }
        }
        return outer.toString();
    }

    private static String fanOutAtOneLevel(String sql, SchemaInfo schema) {
        Map<String, TableInfo> tables = tables(sql, schema);
        Set<TableInfo> used = Set.copyOf(tables.values());
        for (TableInfo child : used) {
            for (ColumnInfo fk : child.getColumns()) {
                if (fk.getReferences() == null) {
                    continue;
                }
                TableInfo parent = schema.table(fk.getReferences().split("\\.")[0]);
                if (parent == null || parent == child || !used.contains(parent)) {
                    continue;
                }
                Matcher m = AGGREGATE.matcher(sql);
                while (m.find()) {
                    List<TableInfo> owner = owners(m.group(2), m.group(3), tables);
                    if (owner.size() == 1 && owner.get(0) == parent) {
                        return m.group() + " is inflated: " + parent.getName() + " is joined to its detail table "
                                + child.getName() + " (" + child.getName() + "." + fk.getName() + " -> "
                                + fk.getReferences() + "), so each " + parent.getName() + " row repeats once per "
                                + child.getName() + " row. Use COUNT(DISTINCT ...) to count " + parent.getName()
                                + ", total " + parent.getName() + " columns without joining " + child.getName()
                                + ", or sum " + child.getName() + " columns instead.";
                    }
                }
            }
        }
        return "";
    }

    /** The SQL to run, notes on what was changed, and a problem that stops the query (empty if none). */
    record CaseFix(String sql, List<String> notes, String problem) {
    }

    /**
     * A text filter whose value is stored only in another case matches nothing and gives a false zero.
     * When exactly one stored value matches ignoring case, the literal is replaced with it; the local
     * model tends to resend the same SQL rather than act on a repair message.
     */
    static CaseFix fixFilterCase(String sql, SchemaInfo schema, DataSource source, QueryExecutor executor,
                                 boolean shareValues) {
        Map<String, TableInfo> tables = tables(sql, schema);
        Matcher m = TEXT_FILTER.matcher(sql);
        StringBuilder fixed = new StringBuilder();
        List<String> notes = new ArrayList<>();
        int copied = 0;
        while (m.find()) {
            String literal = m.group(4);
            String value = literal.replace("''", "'");
            for (TableInfo table : owners(m.group(1), m.group(2), tables)) {
                ColumnInfo column = table.column(m.group(2));
                String col = Tool.quoteIdent(column.getName());
                List<Object> stored = values(executor, source, "SELECT DISTINCT " + col + " FROM "
                        + Tool.quoteIdent(table.getName()) + " WHERE " + col + " = '" + literal
                        + "' COLLATE NOCASE LIMIT 5");
                if (stored.isEmpty() || stored.contains(value)) {
                    continue;
                }
                String name = table.getName() + "." + column.getName();
                if (stored.size() > 1 || !(stored.get(0) instanceof String replacement)) {
                    String hint = shareValues ? "; the stored values are " + quoted(stored)
                            : "; check the stored spelling with column_values";
                    return new CaseFix(sql, notes, name + " has no value '" + value
                            + "'. Text comparisons are case-sensitive" + hint + ". Fix the filter.");
                }
                fixed.append(sql, copied, m.start(4)).append(replacement.replace("'", "''"));
                copied = m.end(4);
                notes.add("Matched '" + value + "' to the stored " + name + " value '" + replacement + "'.");
                break;
            }
        }
        fixed.append(sql.substring(copied));
        return new CaseFix(fixed.toString(), notes, "");
    }

    /**
     * An equality filter on a category column (at most 20 distinct values) asking for a value that is not
     * stored in any case can match no row, so a COUNT or SUM over it would report a false zero.
     */
    static String missingCategory(String sql, SchemaInfo schema, DataSource source, QueryExecutor executor,
                                  boolean shareValues) {
        Map<String, TableInfo> tables = tables(sql, schema);
        Matcher m = TEXT_FILTER.matcher(sql);
        while (m.find()) {
            if (!m.group(3).equals("=")) {
                continue;
            }
            String value = m.group(4).replace("''", "'");
            for (TableInfo table : owners(m.group(1), m.group(2), tables)) {
                ColumnInfo column = table.column(m.group(2));
                String col = Tool.quoteIdent(column.getName());
                List<Object> stored = values(executor, source, "SELECT DISTINCT " + col + " FROM "
                        + Tool.quoteIdent(table.getName()) + " WHERE " + col + " IS NOT NULL ORDER BY 1 LIMIT "
                        + (MAX_CATEGORIES + 1));
                boolean known = stored.stream().anyMatch(v -> String.valueOf(v).equalsIgnoreCase(value));
                if (stored.isEmpty() || stored.size() > MAX_CATEGORIES || known) {
                    continue;
                }
                String listed = shareValues ? " (stored values: " + quoted(stored) + ")" : "";
                return table.getName() + "." + column.getName() + " never has the value '" + value + "'" + listed
                        + ", so no rows can match. If no stored value means the same thing, answer that the "
                        + "data does not record it.";
            }
        }
        return "";
    }

    /**
     * A request that names a stored category value ("delivered orders", "the North region") but SQL that never
     * touches that column answers a broader question than was asked. Mentioning the column anywhere, as a
     * filter, a GROUP BY or a CASE, counts as using it.
     */
    static String unusedMention(String request, String sql, SchemaInfo schema, DataSource source,
                                QueryExecutor executor) {
        String lowerSql = sql.toLowerCase(Locale.ROOT);
        for (TableInfo table : schema.getTables()) {
            for (ColumnInfo column : table.getColumns()) {
                if (column.isPrimaryKey() || !column.getType().toUpperCase(Locale.ROOT).contains("TEXT")
                        || Pattern.compile("\\b" + Pattern.quote(column.getName().toLowerCase(Locale.ROOT)) + "\\b")
                                .matcher(lowerSql).find()) {
                    continue;
                }
                String col = Tool.quoteIdent(column.getName());
                List<Object> stored = values(executor, source, "SELECT DISTINCT " + col + " FROM "
                        + Tool.quoteIdent(table.getName()) + " WHERE " + col + " IS NOT NULL LIMIT "
                        + (MAX_CATEGORIES + 1));
                if (stored.size() > MAX_CATEGORIES) {
                    continue;
                }
                for (Object v : stored) {
                    if (v instanceof String value && value.length() >= 3 && value.matches(".*[A-Za-z].*")
                            && Pattern.compile("\\b" + Pattern.quote(value) + "\\b", Pattern.CASE_INSENSITIVE)
                                    .matcher(request).find()) {
                        String name = table.getName() + "." + column.getName();
                        return "the question asks about '" + value + "' (a value of " + name + "), but the SQL never "
                                + "uses " + name + ". Add the filter " + name + " = '" + value.replace("'", "''")
                                + "' (joining " + table.getName() + " if needed), or group by it if the question "
                                + "compares its values.";
                    }
                }
            }
        }
        return "";
    }

    /**
     * Names the contact-data column if a result shows it for more than one person: by column name, or by
     * values that look like email addresses (which also catches aliases and SELECT *).
     */
    static String personalData(QueryResult result) {
        if (result.rowCount() <= 1) {
            return "";
        }
        List<String> columns = result.getColumns();
        for (int c = 0; c < columns.size(); c++) {
            if (CONTACT_COLUMN.matcher(columns.get(c)).find()) {
                return columns.get(c);
            }
            for (List<Object> row : result.getRows()) {
                if (row.get(c) instanceof String s && EMAIL.matcher(s).find()) {
                    return columns.get(c);
                }
            }
        }
        return "";
    }

    private static List<Object> values(QueryExecutor executor, DataSource source, String sql) {
        try {
            return executor.run(sql, source).getRows().stream().map(row -> row.get(0)).toList();
        } catch (DatasetException e) {
            return List.of();
        }
    }

    private static String quoted(List<Object> values) {
        return String.join(", ", values.stream().map(v -> "'" + v + "'").toList());
    }
}
