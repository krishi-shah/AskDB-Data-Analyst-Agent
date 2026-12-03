package ca.yorku.askdb.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** CSV import: type inference, naming, malformed files and read-only enforcement. */
class CsvDataSourceTest {
    @TempDir
    Path dir;

    private Path csv(String name, String content) throws IOException {
        Path p = dir.resolve(name);
        Files.writeString(p, content);
        return p;
    }

    private static CsvDataSource load(Path... paths) {
        CsvDataSource s = new CsvDataSource(List.of(paths));
        s.connect();
        return s;
    }

    @Test
    void columnTypesAreInferredAndBlanksBecomeNull() throws IOException {
        try (CsvDataSource s = load(csv("t.csv", "id,price,label\n1,2.5,a\n+2,,b\n3,4,\n"))) {
            SchemaInfo schema = new SchemaReader().read(s);
            TableInfo t = schema.table("t");
            assertEquals("INTEGER", t.column("id").getType());
            assertEquals("REAL", t.column("price").getType());
            assertEquals("TEXT", t.column("label").getType());
            QueryResult r = s.execute("SELECT SUM(id), SUM(price) FROM t", 5, 5);
            assertEquals(6L, r.getRows().get(0).get(0));
            assertEquals(6.5, r.getRows().get(0).get(1));
            assertNull(s.execute("SELECT price FROM t WHERE id = 2", 5, 5).getRows().get(0).get(0));
        }
    }

    @Test
    void numberLikeCodesWithLetterBecomeText() throws IOException {
        try (CsvDataSource s = load(csv("codes.csv", "code\n001\n002\nA03\n"))) {
            assertEquals("TEXT", new SchemaReader().read(s).table("codes").column("code").getType());
            assertEquals("001", s.execute("SELECT code FROM codes LIMIT 1", 5, 5).getRows().get(0).get(0));
        }
    }

    @Test
    void tableNamesAreSanitisedAndDeduplicated() throws IOException {
        Path a = csv("2024 Sales-Report.csv", "x\n1\n");
        Path sub = Files.createDirectory(dir.resolve("other"));
        Path b = sub.resolve("2024 Sales-Report.csv");
        Files.writeString(b, "x\n2\n");
        try (CsvDataSource s = load(a, b)) {
            assertEquals(List.of("t_2024_sales_report", "t_2024_sales_report_2"), s.listTables());
        }
    }

    @Test
    void headerNamesWithSymbolsAreCleaned() throws IOException {
        try (CsvDataSource s = load(csv("h.csv", "Order Total ($),#\n5,6\n"))) {
            TableInfo t = new SchemaReader().read(s).table("h");
            assertEquals(List.of("Order_Total", "col1"), t.getColumns().stream().map(ColumnInfo::getName).toList());
        }
    }

    @Test
    void emptyFileIsRejected() throws IOException {
        Path p = csv("empty.csv", "");
        assertThrows(DatasetException.ImportFailed.class, () -> load(p));
    }

    @Test
    void raggedRowIsRejectedWithLineNumber() throws IOException {
        Path p = csv("bad.csv", "a,b\n1,2\n3\n");
        DatasetException e = assertThrows(DatasetException.ImportFailed.class, () -> load(p));
        assertTrue(e.getMessage().contains("line 2"), e.getMessage());
    }

    @Test
    void nonUtf8FileIsRejected() throws IOException {
        Path p = dir.resolve("latin1.csv");
        Files.write(p, new byte[] {'n', 'a', 'm', 'e', '\n', (byte) 0xE9, 't', 'e', '\n'});
        DatasetException e = assertThrows(DatasetException.ImportFailed.class, () -> load(p));
        assertTrue(e.getMessage().contains("UTF-8"), e.getMessage());
    }

    @Test
    void missingFileIsReportedByName() {
        DatasetException e = assertThrows(DatasetException.ImportFailed.class, () -> load(dir.resolve("gone.csv")));
        assertTrue(e.getMessage().contains("gone.csv was not found"), e.getMessage());
    }

    @Test
    void loadedCsvIsQueryOnly() throws IOException {
        try (CsvDataSource s = load(csv("t.csv", "a\n1\n"))) {
            assertThrows(SQLException.class, () -> {
                try (Statement st = s.connection().createStatement()) {
                    st.executeUpdate("DELETE FROM t");
                }
            });
        }
    }
}
