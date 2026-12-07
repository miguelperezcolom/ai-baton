package io.mateu.baton.agent;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TodayTest {

    @Test
    void tells_the_model_the_date_and_the_weekday() {
        var clock = Clock.fixed(Instant.parse("2026-12-07T09:00:00Z"), ZoneId.of("Europe/Madrid"));
        assertEquals("Today's date is 2026-12-07 (Monday).", Today.line(clock));
    }
}
