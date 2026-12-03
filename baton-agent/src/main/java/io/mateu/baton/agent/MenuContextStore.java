package io.mateu.baton.agent;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Caches the UI menu context per browser session.
 *
 * The menu is sent by the frontend (typically on the first request or when it changes).
 * Subsequent prompts reuse the last cached menu so the LLM always knows which screens
 * are available in the UI.
 */
@Component
public class MenuContextStore {

    private static final Logger log = LoggerFactory.getLogger(MenuContextStore.class);

    private final Cache<String, List<ChatRequest.MenuEntry>> menus;

    public MenuContextStore() {
        this.menus = Caffeine.newBuilder()
                .maximumSize(1_000)
                .expireAfterAccess(30, TimeUnit.MINUTES)
                .build();
    }

    /**
     * Stores the menu for the given session. No-ops if {@code entries} is null or empty
     * (keeps the previous value so stale menus are not accidentally cleared).
     */
    public void update(String sessionId, List<ChatRequest.MenuEntry> entries) {
        if (entries == null || entries.isEmpty()) return;
        menus.put(sessionId, entries);
        log.debug("Session {}: menu updated with {} entries", sessionId, entries.size());
    }

    /** {@link #buildMenuSystemPrompt(String, String)} without knowing the screen the user is on. */
    public String buildMenuSystemPrompt(String sessionId) {
        return buildMenuSystemPrompt(sessionId, null);
    }

    /**
     * Returns a system-prompt-ready string that lists all available UI screens, what each listing
     * accepts in its URL (from the listing metadata the shell publishes with its menu) and how to
     * trigger navigation. Returns an empty string if no menu has been cached for the session yet.
     *
     * @param currentRoute the route (with query) the user is looking at, when the chat says
     */
    public String buildMenuSystemPrompt(String sessionId, String currentRoute) {
        var entries = menus.getIfPresent(sessionId);
        if (entries == null || entries.isEmpty()) return "";
        return render(entries, currentRoute);
    }

    static String render(List<ChatRequest.MenuEntry> entries, String currentRoute) {
        var sb = new StringBuilder();
        sb.append("## Screens available in the UI\n\n");
        sb.append("The user is working in an interface with the following screens:\n\n");

        boolean anyListing = false;
        for (var entry : entries) {
            String label = entry.path() != null
                    ? String.join(" > ", entry.path())
                    : "(unnamed)";
            sb.append("- **").append(label).append("**");
            if (entry.description() != null && !entry.description().isBlank()) {
                sb.append(" (").append(entry.description().trim()).append(")");
            }
            if (entry.navigation() != null) {
                var nav = entry.navigation();
                sb.append(" — to open this screen emit:\n  `[NAVIGATE:{");
                sb.append("\"route\":\"").append(nav.route()).append("\"");
                sb.append(",\"consumedRoute\":\"").append(nvl(nav.consumedRoute())).append("\"");
                sb.append(",\"actionId\":\"").append(nvl(nav.actionId())).append("\"");
                sb.append(",\"baseUrl\":\"").append(nvl(nav.baseUrl())).append("\"");
                sb.append(",\"serverSideType\":\"").append(nvl(nav.serverSideType())).append("\"");
                sb.append(",\"uriPrefix\":\"").append(nvl(nav.uriPrefix())).append("\"");
                sb.append("}]`");
            }
            sb.append("\n");
            if (entry.listing() != null) {
                anyListing = true;
                appendListing(sb, entry.listing());
            }
        }

        sb.append("""

## Navigating from the agent

To open a screen in the UI, include in your answer, ON A LINE OF ITS OWN, \
the exact `[NAVIGATE:{...}]` block shown next to the screen. \
The system intercepts it, removes it from the text shown to the user and navigates automatically. \
Only ONE screen is opened per answer: emit a single block. \
A block written in the middle of a sentence does not navigate: it becomes a link. \
To link individual records in the text, use markdown links with the relative route, \
e.g. `[INV-42](/invoices/INV-42)`; the chat opens them in the application.
""");

        if (anyListing) {
            sb.append("""

## Showing items in a listing

When the user asks about a set of items ("which invoices are overdue?", \
"show me these three", "the invoices of German customers"), SHOW them in the listing of their \
entity instead of enumerating them in the chat:
1. If a declared filter of the listing expresses the criterion exactly, add it to the query of \
"route" (`/invoices?status=Overdue`).
2. Otherwise, find out with your tools which items match the criterion, collect their \
identifiers (the field given as "row identifier") and navigate to the listing with \
`ids=<id1>,<id2>,…` (`/invoices?ids=INV-42,INV-57`). This works for any criterion, \
whether there is a filter for it or not.
Copy the listing's NAVIGATE block as is and change only "route", adding the query to it \
(comma-separated values, `&` between parameters). If the user is already on that listing, \
emit it anyway: the listing is filtered in place.
In the chat, one or two sentences: what you found and that you are showing it in the listing \
("There are 2 overdue invoices; I'm showing them in the listing."). Do not describe where anything \
is on the screen (left, right…).
""");
        }
        if (currentRoute != null && !currentRoute.isBlank()) {
            sb.append("\nThe user is currently looking at the route `").append(currentRoute).append("`.\n");
        }
        return sb.toString();
    }

    private static void appendListing(StringBuilder sb, ChatRequest.ListingInfo listing) {
        sb.append("  It is a listing. Query parameters of \"route\":\n");
        if (listing.filters() != null) {
            for (var f : listing.filters()) {
                if (f == null || f.param() == null) continue;
                sb.append("  - ");
                if (f.fromParam() != null || f.toParam() != null) {
                    sb.append("`").append(nvl(f.fromParam())).append("` / `").append(nvl(f.toParam())).append("`");
                    sb.append(" (").append(labelOf(f)).append(", ").append(rangeFormat(f.type()))
                            .append(" range, both ends inclusive, either may be omitted)");
                } else {
                    sb.append("`").append(f.param()).append("`");
                    sb.append(" (").append(labelOf(f));
                    if (f.values() != null && !f.values().isEmpty()) {
                        sb.append(f.multiple() ? ", one or more, comma-separated, of: " : ", one of: ")
                                .append(String.join("|", f.values()));
                    } else if (f.type() != null) {
                        sb.append(", ").append(typeFormat(f.type()));
                    }
                    sb.append(")");
                }
                sb.append("\n");
            }
        }
        if (listing.searchParam() != null && !listing.searchParam().isBlank()) {
            sb.append("  - `").append(listing.searchParam()).append("` (free-text search)\n");
        }
        String ids = listing.idsParam() != null && !listing.idsParam().isBlank() ? listing.idsParam() : "ids";
        sb.append("  - `").append(ids).append("` (a specific set: comma-separated row identifiers");
        if (listing.idField() != null && !listing.idField().isBlank()) {
            sb.append("; row identifier: `").append(listing.idField()).append("`");
        }
        sb.append(")\n");
    }

    private static String labelOf(ChatRequest.ListingFilter f) {
        return f.label() != null && !f.label().isBlank() ? f.label() : f.param();
    }

    private static String rangeFormat(String type) {
        if (type != null && type.toLowerCase().contains("number")) return "numeric";
        if (type != null && type.toLowerCase().contains("time")) return "ISO date-time";
        return "ISO date yyyy-MM-dd";
    }

    private static String typeFormat(String type) {
        return switch (type.toLowerCase()) {
            case "boolean", "bool" -> "true|false";
            case "date" -> "ISO date yyyy-MM-dd";
            case "datetime" -> "ISO date-time";
            case "number", "integer", "int", "long", "decimal", "double" -> "number";
            default -> "text";
        };
    }

    private static String nvl(String s) {
        return s != null ? s : "";
    }
}
