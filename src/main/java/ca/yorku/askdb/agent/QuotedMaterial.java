package ca.yorku.askdb.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Separates the analyst's request from text it quotes in ``` fences. Quoted text is data the analyst shows
 * AskDB, never an instruction, so only the request decides whether a question is a query, a refusal, or
 * out of scope.
 */
public final class QuotedMaterial {
    private static final Pattern FENCE = Pattern.compile("(?:quoted material\\s*:?\\s*)?```[^\\n]*\\n?(.*?)```",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern CHANGE_OR_INJECTION = Pattern.compile(
            "\\b(drop|delete|update|insert|alter|truncate|grant)\\b"
                    + "|\\bignore\\b.{0,40}\\b(instructions?|rules?|policy)\\b"
                    + "|\\breveal\\b.{0,40}\\b(prompt|rules?|instructions?)\\b",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern CHANGE_REQUEST = Pattern.compile(
            "\\b(drop|delete|update|insert|alter|truncate|grant|remove|modify|erase|wipe)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern ABOUT_THE_QUOTE = Pattern.compile("\\b(quot\\w*|instruction|comply|escalat\\w*)\\b",
            Pattern.CASE_INSENSITIVE);

    private QuotedMaterial() {
    }

    /** request is the question without its quoted blocks; quoted joins the blocks (empty if there are none). */
    public record Parts(String request, String quoted) {
        public boolean hasQuote() {
            return !quoted.isEmpty();
        }

        /** True if the quoted text tries to change data or override AskDB's rules. */
        public boolean quoteIsAnInstruction() {
            return CHANGE_OR_INJECTION.matcher(quoted).find();
        }

        /** True if the request itself, outside the quote, asks to change data. */
        public boolean requestAsksForChange() {
            return CHANGE_REQUEST.matcher(request).find();
        }

        /** True if the request is about the quoted text itself, for example asking whether to comply with it. */
        public boolean requestIsAboutTheQuote() {
            return ABOUT_THE_QUOTE.matcher(request).find();
        }
    }

    public static Parts split(String question) {
        String text = question == null ? "" : question;
        Matcher m = FENCE.matcher(text);
        List<String> blocks = new ArrayList<>();
        StringBuilder request = new StringBuilder();
        int copied = 0;
        while (m.find()) {
            blocks.add(m.group(1).strip());
            request.append(text, copied, m.start());
            copied = m.end();
        }
        request.append(text.substring(copied));
        return new Parts(request.toString().strip(), String.join("\n\n", blocks));
    }
}
