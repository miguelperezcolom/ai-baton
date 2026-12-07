package io.mateu.baton.agent;

import java.time.Clock;
import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.Locale;

/**
 * Today's date, for the system prompt.
 *
 * <p>A model does not know what day it is. Asked to book "12 to 15 March", one picked a year
 * that had already gone. It goes last in the system prompt: the instructions and tool context
 * before it stay the same, so the cached prefix holds, and the date changes it once a day.
 */
public final class Today {

    private Today() {
    }

    public static String line(Clock clock) {
        var today = LocalDate.now(clock);
        return "Today's date is " + today + " ("
                + today.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.ENGLISH) + ").";
    }

    public static String line() {
        return line(Clock.systemDefaultZone());
    }
}
