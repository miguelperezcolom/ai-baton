package io.mateu.baton.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The answer that left the user with «Nora Duarte: » and nothing after it: the model wrote one
 * NAVIGATE marker per invoice, inline, as if they were links. Every marker was stripped and every
 * one navigated.
 */
class NavigationMarkersTest {

    static final ObjectMapper JSON = new ObjectMapper();

    static String marker(String route) {
        return "[NAVIGATE:{\"route\":\"" + route + "\",\"consumedRoute\":\"\",\"actionId\":\"\","
                + "\"baseUrl\":\"/_billing\",\"serverSideType\":\"com.example.billing.ui.InvoiceHome\","
                + "\"uriPrefix\":\"\"}]";
    }

    /** The answer as the agent wrote it in the conversation that was reported. */
    static final String INLINE_LINKS_ANSWER = "No, it cannot filter by ids. To look at a specific invoice, "
            + "open its own page:\n\n"
            + "- Nora Duarte: " + marker("/invoices/INV-42") + "\n"
            + "- Giulia Okafor: " + marker("/invoices/INV-57") + "\n";

    @Test
    void inlineMarkersBecomeLinksAndNothingNavigates() {
        var parsed = NavigationMarkers.parse(INLINE_LINKS_ANSWER, JSON);

        assertTrue(parsed.cleanText().contains("- Nora Duarte: [INV-42](/invoices/INV-42)"), parsed.cleanText());
        assertTrue(parsed.cleanText().contains("- Giulia Okafor: [INV-57](/invoices/INV-57)"), parsed.cleanText());
        assertFalse(parsed.cleanText().contains("NAVIGATE"));
        assertTrue(parsed.navigations().isEmpty());
    }

    @Test
    void aMarkerOnItsOwnLineNavigates() {
        var parsed = NavigationMarkers.parse("There are 2 overdue invoices; I'm showing them in the listing.\n"
                + marker("/invoices?status=Overdue"), JSON);

        assertEquals("There are 2 overdue invoices; I'm showing them in the listing.", parsed.cleanText());
        assertEquals(1, parsed.navigations().size());
        assertTrue(parsed.navigations().get(0).contains("\"route\":\"/invoices?status=Overdue\""));
    }

    @Test
    void aSingleInlineMarkerStillNavigatesAsBefore() {
        var parsed = NavigationMarkers.parse("Opening the listing for you. " + marker("/invoices"), JSON);

        assertEquals("Opening the listing for you.", parsed.cleanText());
        assertEquals(1, parsed.navigations().size());
    }

    @Test
    void ofSeveralCommandsOnlyTheLastNavigatesAndTheOthersStayAsLinks() {
        var parsed = NavigationMarkers.parse(marker("/invoices/INV-42") + "\n"
                + marker("/invoices?ids=INV-42,INV-57"), JSON);

        assertEquals("[INV-42](/invoices/INV-42)", parsed.cleanText());
        assertEquals(1, parsed.navigations().size());
        assertTrue(parsed.navigations().get(0).contains("ids=INV-42,INV-57"));
    }

    @Test
    void aMalformedMarkerIsDroppedAndNeverNavigates() {
        var parsed = NavigationMarkers.parse("Hello [NAVIGATE:{route:x}] bye", JSON);

        assertEquals("Hello  bye", parsed.cleanText());
        assertTrue(parsed.navigations().isEmpty());
    }

    @Test
    void theStreamShowsTheSameLinksTheFinalAnswerHas() {
        // in small chunks, as the model streams it, splitting the markers anywhere
        var chunks = new ArrayList<String>();
        for (int i = 0; i < INLINE_LINKS_ANSWER.length(); i += 7) {
            chunks.add(INLINE_LINKS_ANSWER.substring(i, Math.min(INLINE_LINKS_ANSWER.length(), i + 7)));
        }
        var streamed = NavigationMarkerFilterTest.through(chunks);

        // the second link is known to be a link while streaming; the first may still have been the
        // answer's only marker, so it shows once the final text replaces the streamed one
        assertTrue(streamed.contains("- Giulia Okafor: [INV-57](/invoices/INV-57)"), streamed);
        assertFalse(streamed.contains("NAVIGATE"), streamed);
        assertTrue(NavigationMarkers.parse(INLINE_LINKS_ANSWER, JSON).cleanText()
                .contains("[INV-42](/invoices/INV-42)"));
    }

    @Test
    void theLinkIsLabelledWithTheRoutesLastSegment() {
        assertEquals("[INV-42](/invoices/INV-42)", NavigationMarkers.link("{\"route\":\"/invoices/INV-42\"}"));
        assertEquals("[invoices](/invoices?status=Overdue)",
                NavigationMarkers.link("{\"route\":\"/invoices?status=Overdue\"}"));
        assertNull(NavigationMarkers.link("{\"route\":\"\"}"));
    }
}
