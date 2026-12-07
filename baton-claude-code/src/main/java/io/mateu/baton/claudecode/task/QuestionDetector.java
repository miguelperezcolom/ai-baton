package io.mateu.baton.claudecode.task;

import java.util.regex.Pattern;

/**
 * Whether a task's final answer ends by asking its owner something: then it "needs you".
 *
 * <p>Conservative on purpose, since a false "needs you" sends a notification for nothing: only the
 * last paragraph counts, only when it ends with a question mark, and not when the answer ends in
 * code (a question mark there is code, not a question). A task that must ask says so with its
 * {@code needs_input} tool instead, which is never guessed.
 */
final class QuestionDetector {

    static final int MAX = 1_000;
    private static final Pattern TRAILING_MARKUP = Pattern.compile("[\\s*_`)\\]\"'»]+$");

    private QuestionDetector() {
    }

    /** The question the text ends with, or null. */
    static String question(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        var s = text.strip();
        if (s.endsWith("```")) {
            return null;
        }
        var paragraphs = s.split("\\n\\s*\\n");
        var last = paragraphs[paragraphs.length - 1].strip();
        var bare = TRAILING_MARKUP.matcher(last).replaceAll("");
        if (!bare.endsWith("?") && !bare.endsWith("？")) {
            return null;
        }
        return last.length() > MAX ? "…" + last.substring(last.length() - MAX + 1) : last;
    }
}
