package io.mateu.baton.claudecode.run;

import java.util.List;
import java.util.Locale;

/**
 * The model and effort a task may ask Claude Code for, checked before they reach the command line.
 * Temperature is not one of them: Claude Code does not take it.
 */
public final class ClaudeOptions {

    /** What {@code claude --effort} accepts. */
    public static final List<String> EFFORTS = List.of("low", "medium", "high", "xhigh", "max");

    /**
     * An alias ({@code opus}, {@code sonnet}, {@code haiku}, {@code fable}) or a full model id
     * ({@code claude-opus-4-1}, {@code claude-sonnet-4-5[1m]}): letters, digits, '.', '_', '-', ':'
     * and an optional {@code [1m]}-style suffix; never starting with '-', so it cannot be read as an option.
     */
    private static final String MODEL = "[A-Za-z0-9][A-Za-z0-9._:-]{0,99}(\\[[A-Za-z0-9]{1,10}])?";

    private ClaudeOptions() {
    }

    /** The model, trimmed; null when blank. */
    public static String model(String model) {
        if (model == null || model.isBlank()) {
            return null;
        }
        var m = model.strip();
        if (!m.matches(MODEL)) {
            throw new IllegalArgumentException("'" + m + "' is not a model: an alias such as opus, sonnet, "
                    + "haiku or fable, or a full model id such as claude-opus-4-1.");
        }
        return m;
    }

    /** The effort, lower-cased; null when blank. */
    public static String effort(String effort) {
        if (effort == null || effort.isBlank()) {
            return null;
        }
        var e = effort.strip().toLowerCase(Locale.ROOT);
        if (!EFFORTS.contains(e)) {
            throw new IllegalArgumentException("'" + effort.strip() + "' is not an effort: "
                    + String.join(", ", EFFORTS) + ".");
        }
        return e;
    }
}
