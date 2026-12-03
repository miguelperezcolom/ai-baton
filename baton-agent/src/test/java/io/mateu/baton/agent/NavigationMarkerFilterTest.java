package io.mateu.baton.agent;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NavigationMarkerFilterTest {

    static String through(List<String> chunks) {
        var filter = new NavigationMarkerFilter();
        var sb = new StringBuilder();
        chunks.forEach(c -> sb.append(filter.feed(c)));
        return sb.append(filter.finish()).toString();
    }

    @Test
    void plainTextPassesAsItComes() {
        var filter = new NavigationMarkerFilter();
        assertEquals("Hello, ", filter.feed("Hello, "));
        assertEquals("how are you?", filter.feed("how are you?"));
    }

    @Test
    void aWholeMarkerIsDropped() {
        assertEquals("Taking you.  Done.", through(List.of("Taking you. [NAVIGATE:{\"route\":\"/x\"}] Done.")));
    }

    @Test
    void aMarkerSplitAcrossChunksNeverShows() {
        var filter = new NavigationMarkerFilter();
        assertEquals("Taking you ", filter.feed("Taking you ["));
        assertEquals("", filter.feed("NAVI"));
        assertEquals("", filter.feed("GATE:{\"route\":"));
        assertEquals(" now.", filter.feed("\"/x\"}] now."));
    }

    @Test
    void aBracketThatIsNotAMarkerIsReleased() {
        var filter = new NavigationMarkerFilter();
        assertEquals("See ", filter.feed("See [N"));
        assertEquals("[Note] here", filter.feed("ote] here"));
        assertEquals("[1] and [2]", through(List.of("[1] and [", "2]")));
    }

    @Test
    void theEndReleasesAnUnfinishedBracketAndDropsAnUnclosedMarker() {
        assertEquals("Price [NAV", through(List.of("Price [NAV")));
        assertEquals("Taking you ", through(List.of("Taking you [NAVIGATE:{\"route\":")));
    }
}
