package ca.yorku.askdb.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** .env parsing, the key placeholder and numeric overrides used by the evaluation image. */
class SettingsTest {
    @TempDir
    Path dir;

    @Test
    void envFileSkipsCommentsAndStripsQuotes() throws IOException {
        Path env = dir.resolve(".env");
        Files.writeString(env, """
                # local keys
                OLLAMA_MODEL = "qwen2.5-coder:3b"
                ASKDB_POLICY='cheap_first'
                BROKEN LINE
                EMPTY=
                URL=http://a/b?x=1
                """);
        Map<String, String> values = Settings.readEnvFile(env);
        assertEquals("qwen2.5-coder:3b", values.get("OLLAMA_MODEL"));
        assertEquals("cheap_first", values.get("ASKDB_POLICY"));
        assertEquals("http://a/b?x=1", values.get("URL"));
        assertEquals("", values.get("EMPTY"));
        assertEquals(4, values.size());
    }

    @Test
    void missingEnvFileGivesNoValues() {
        assertTrue(Settings.readEnvFile(dir.resolve("nope")).isEmpty());
        assertTrue(Settings.readEnvFile(null).isEmpty());
    }

    @Test
    void placeholderKeyIsTreatedAsMissingAndUrlSlashIsTrimmed() throws IOException {
        Path env = dir.resolve(".env");
        Files.writeString(env, "GEMINI_API_KEY=" + Settings.PLACEHOLDER + "\nOLLAMA_URL=http://h:1/\n");
        Settings s = Settings.load(env);
        if (System.getenv("GEMINI_API_KEY") == null) {
            assertNull(s.geminiApiKey);
        }
        if (System.getenv("OLLAMA_URL") == null) {
            assertEquals("http://h:1", s.ollamaUrl);
        }
    }

    @Test
    void numericOverridesKeepTheDefaultWhenInvalid() throws IOException {
        assertEquals(5, Settings.positiveInt(" 5 ", 8));
        assertEquals(8, Settings.positiveInt("0", 8));
        assertEquals(8, Settings.positiveInt("-3", 8));
        assertEquals(8, Settings.positiveInt("five", 8));
        assertEquals(8, Settings.positiveInt(null, 8));
        Path env = dir.resolve(".env");
        Files.writeString(env, "ASKDB_MAX_STEPS=4\nASKDB_LLM_TIMEOUT_S=abc\n");
        Settings s = Settings.load(env);
        if (System.getenv("ASKDB_MAX_STEPS") == null) {
            assertEquals(4, s.maxSteps);
        }
        if (System.getenv("ASKDB_LLM_TIMEOUT_S") == null) {
            assertEquals(180.0, s.llmTimeoutS);
        }
    }
}
