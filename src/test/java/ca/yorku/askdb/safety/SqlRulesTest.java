package ca.yorku.askdb.safety;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Each decorator on its own, then the full chain, including SQL that hides keywords in comments. */
class SqlRulesTest {
    private final SqlRule end = new PassThroughRule();

    @Test
    void singleStatementStripsTrailingSemicolons() {
        ValidationResult r = new SingleStatementRule(end).check("  SELECT 1 ;;  ");
        assertTrue(r.ok());
        assertEquals("SELECT 1", r.sql());
    }

    @Test
    void singleStatementIgnoresSemicolonsInLiteralsAndComments() {
        assertTrue(new SingleStatementRule(end).check("SELECT ';' AS a -- x; y\n").ok());
        assertTrue(new SingleStatementRule(end).check("SELECT 1 /* a; b */").ok());
    }

    @Test
    void singleStatementRejectsSecondStatementAfterComment() {
        ValidationResult r = new SingleStatementRule(end).check("SELECT 1 /* c */; SELECT 2");
        assertFalse(r.ok());
        assertEquals("single_statement", r.rule());
    }

    @ParameterizedTest
    @ValueSource(strings = {"PRAGMA table_info(orders)", "EXPLAIN SELECT 1", "VALUES (1)", "", "   "})
    void readOnlyAcceptsOnlySelectOrWith(String sql) {
        ValidationResult r = new ReadOnlyRule(end).check(sql);
        assertFalse(r.ok());
        assertEquals("read_only", r.rule());
    }

    @ParameterizedTest
    @ValueSource(strings = {"SELECT updated_at, created FROM t", "SELECT name AS \"update\" FROM customers",
            "SELECT 'please delete me' AS note", "SELECT [drop] FROM t"})
    void readOnlyDoesNotFlagKeywordsInsideNamesOrQuotes(String sql) {
        assertTrue(new ReadOnlyRule(end).check(sql).ok(), sql);
    }

    @ParameterizedTest
    @ValueSource(strings = {"WITH x AS (SELECT 1) INSERT INTO t SELECT * FROM x",
            "SELECT 1 UNION SELECT 2; REPLACE INTO t VALUES (1)", "select * from t; vacuum"})
    void readOnlyCatchesWritesAfterAReadPrefix(String sql) {
        assertFalse(new ReadOnlyRule(end).check(sql).ok());
    }

    @ParameterizedTest
    @ValueSource(strings = {"SELECT * FROM SQLITE_MASTER", "SELECT * FROM pragma_table_info('orders')",
            "SELECT readfile('/etc/passwd')", "SELECT * FROM sqlite_schema"})
    void forbiddenObjectsAreCaseInsensitiveAndCoverPragmaFunctions(String sql) {
        ValidationResult r = new ForbiddenObjectRule(end).check(sql);
        assertFalse(r.ok(), sql);
        assertEquals("forbidden_object", r.rule());
    }

    @Test
    void forbiddenWordInsideLiteralIsAllowed() {
        assertTrue(new ForbiddenObjectRule(end).check("SELECT 'attach the file' AS note").ok());
    }

    @Test
    void rowLimitWrapsTheQuery() {
        ValidationResult r = new RowLimitRule(end, 7).check("SELECT region FROM customers");
        assertTrue(r.ok());
        assertTrue(r.sql().startsWith("SELECT * FROM ("));
        assertTrue(r.sql().endsWith("LIMIT 7"));
    }

    @Test
    void rowLimitedQueryWithTrailingLineCommentStillRuns() throws Exception {
        String limited = new SqlValidator(5).validate("SELECT 1 AS x -- the answer").sql();
        try (Connection c = DriverManager.getConnection("jdbc:sqlite::memory:");
             Statement st = c.createStatement(); ResultSet rs = st.executeQuery(limited)) {
            assertTrue(rs.next());
            assertEquals(1, rs.getInt("x"));
        }
    }

    @Test
    void chainStopsAtTheFirstFailingRule() {
        ValidationResult r = new SqlValidator(10).validate("DELETE FROM orders; SELECT * FROM sqlite_master");
        assertEquals("single_statement", r.rule());
        r = new SqlValidator(10).validate("DELETE FROM sqlite_master");
        assertEquals("read_only", r.rule());
    }

    @Test
    void nullSqlIsRejectedNotThrown() {
        assertFalse(new SqlValidator(10).validate(null).ok());
    }

    @Test
    void stripLiteralsHandlesEscapedQuotesAndUnclosedComments() {
        assertEquals("SELECT '' AS a", SqlRule.stripLiteralsAndComments("SELECT 'it''s; drop' AS a"));
        assertEquals("SELECT 1  ", SqlRule.stripLiteralsAndComments("SELECT 1 /* never closed; drop"));
    }
}
