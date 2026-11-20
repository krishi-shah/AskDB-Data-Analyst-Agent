package ca.yorku.askdb.presentation.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AskInputTest {
    @TempDir
    Path tmp;

    @Test
    void readsQuestionFromFile() throws Exception {
        Path task = tmp.resolve("task.txt");
        Files.writeString(task, "Which product category had the highest revenue in 2025?\n",
                StandardCharsets.UTF_8);
        String q = CliApp.resolveQuestion(null, task, new BufferedReader(new StringReader("")));
        assertEquals("Which product category had the highest revenue in 2025?", q);
    }

    @Test
    void readsQuestionFromStdin() throws Exception {
        BufferedReader stdin = new BufferedReader(new StringReader("How many orders were delivered?\n"));
        String q = CliApp.resolveQuestion(null, Path.of("-"), stdin);
        assertEquals("How many orders were delivered?", q);
    }

    @Test
    void usesPositionalQuestion() throws Exception {
        String q = CliApp.resolveQuestion("  Monthly revenue  ", null, new BufferedReader(new StringReader("")));
        assertEquals("Monthly revenue", q);
    }

    @Test
    void rejectsBothOrNeither() {
        IllegalArgumentException both = assertThrows(IllegalArgumentException.class,
                () -> CliApp.resolveQuestion("q", Path.of("task.txt"), new BufferedReader(new StringReader(""))));
        assertTrue(both.getMessage().contains("--input"));

        IllegalArgumentException neither = assertThrows(IllegalArgumentException.class,
                () -> CliApp.resolveQuestion(null, null, new BufferedReader(new StringReader(""))));
        assertTrue(neither.getMessage().contains("--input"));
    }

    @Test
    void rejectsEmptyFile() throws Exception {
        Path empty = tmp.resolve("empty.txt");
        Files.writeString(empty, "  \n", StandardCharsets.UTF_8);
        assertThrows(IllegalArgumentException.class,
                () -> CliApp.resolveQuestion(null, empty, new BufferedReader(new StringReader(""))));
    }
}
