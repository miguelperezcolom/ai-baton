package io.mateu.baton.agent;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MenuContextStoreTest {

    static final ChatRequest.NavigationDetail INVOICES_NAV = new ChatRequest.NavigationDetail("/invoices",
            "", "", "/_billing", "com.example.billing.ui.InvoiceHome", "");

    static final ChatRequest.ListingInfo INVOICES_LISTING = new ChatRequest.ListingInfo("id", "ids", "searchText",
            List.of(new ChatRequest.ListingFilter("customer", "Customer", "string", false, null, null, null),
                    new ChatRequest.ListingFilter("status", "Status", "enum", true,
                            List.of("Draft", "Issued", "Overdue"), null, null),
                    new ChatRequest.ListingFilter("issued", "Issued", "dateRange", false, null,
                            "issued_from", "issued_to")));

    @Test
    void aListingTellsTheAgentItsUrlFiltersAndTheIdSet() {
        var store = new MenuContextStore();
        store.update("s", List.of(new ChatRequest.MenuEntry(List.of("Billing", "Invoices"), INVOICES_NAV,
                null, INVOICES_LISTING)));

        var prompt = store.buildMenuSystemPrompt("s", "/invoices");

        assertTrue(prompt.contains("`status` (Status, one or more, comma-separated, of: Draft|Issued|Overdue)"), prompt);
        assertTrue(prompt.contains("`issued_from` / `issued_to` (Issued, ISO date yyyy-MM-dd range"), prompt);
        assertTrue(prompt.contains("`customer` (Customer, text)"), prompt);
        assertTrue(prompt.contains("`searchText` (free-text search)"), prompt);
        assertTrue(prompt.contains("`ids` (a specific set"), prompt);
        assertTrue(prompt.contains("row identifier: `id`"), prompt);
        assertTrue(prompt.contains("/invoices?ids=INV-42,INV-57"), prompt);
        assertTrue(prompt.contains("The user is currently looking at the route `/invoices`"), prompt);
        assertFalse(prompt.contains("on the left"), prompt);
        assertTrue(prompt.contains("Do not describe where anything"), prompt);
    }

    @Test
    void aShellWithoutListingMetadataGetsTheMenuAsBefore() {
        var store = new MenuContextStore();
        store.update("s", List.of(new ChatRequest.MenuEntry(List.of("Billing", "Invoices"), INVOICES_NAV)));

        var prompt = store.buildMenuSystemPrompt("s");

        assertTrue(prompt.contains("**Billing > Invoices**"), prompt);
        assertTrue(prompt.contains("[NAVIGATE:{\"route\":\"/invoices\""), prompt);
        assertFalse(prompt.contains("Showing items in a listing"), prompt);
        assertFalse(prompt.contains("It is a listing"), prompt);
    }

    @Test
    void theScreenRouteFallsBackToTheChatsContextUrl() {
        var request = new ChatRequest("hello", "s", null, null, null,
                java.util.Map.of("url", "/invoices?status=Overdue"));
        assertEquals("/invoices?status=Overdue", request.screenRoute());
        assertEquals("/x", new ChatRequest("hello", "s", null, "/x", null).screenRoute());
    }
}
