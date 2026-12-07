package io.mateu.baton.controlplane.infra.in.ui.pages.activity;

import io.mateu.baton.controlplane.application.out.query.ClaudeCodeAccountQueryService;
import io.mateu.baton.controlplane.application.out.query.dto.ClaudeCodeAccountDto;
import io.mateu.baton.controlplane.infra.out.claudecode.ClaudeCodeActivityClient;
import io.mateu.uidl.data.ListingData;
import io.mateu.uidl.data.Option;
import io.mateu.uidl.data.Pageable;
import io.mateu.uidl.interfaces.HttpRequest;
import io.mateu.uidl.interfaces.LookupLabelSupplier;
import io.mateu.uidl.interfaces.LookupOptionsSupplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The New task form's choices: the accounts the signed-in person may ask a task of (the enabled
 * ones they own, as baton-claude-code names them) and the chosen account's repositories.
 *
 * <p>Only a convenience: baton-claude-code checks the person's token against the account's owner
 * when the task is asked for, whatever the form offered. Activity administrators get their own
 * accounts here too: asking a task of someone else's Claude Code is the owner's alone.
 */
@Service
@RequiredArgsConstructor
public class ActivityNewTaskOptions implements LookupOptionsSupplier, LookupLabelSupplier {

    final ClaudeCodeAccountQueryService accounts;
    final ClaudeCodeActivityClient client;

    @Override
    public ListingData<Option> search(String fieldName, String searchText, Pageable pageable, HttpRequest request) {
        var text = searchText == null ? "" : searchText.toLowerCase(Locale.ROOT);
        List<Option> options;
        if ("newRepository".equals(fieldName)) {
            var account = state(request, "newAccount");
            options = account == null ? List.of() : find(account).map(a -> a.settings().repositories()).orElse(List.of())
                    .stream().map(r -> new Option(r, r)).toList();
        } else {
            String user;
            try {
                user = client.activity(false, ActivityPage.bearer(request)).user();
            } catch (ClaudeCodeActivityClient.RefusedException e) {
                user = null;
            }
            options = owned(accounts.all(), user).stream().map(a -> new Option(a.id(), label(a))).toList();
        }
        return ListingData.of(options.stream()
                .filter(o -> text.isBlank() || o.label().toLowerCase(Locale.ROOT).contains(text)).toList());
    }

    @Override
    public String label(String fieldName, Object id, HttpRequest request) {
        if (id == null) {
            return "";
        }
        if ("newRepository".equals(fieldName)) {
            return String.valueOf(id);
        }
        return find(String.valueOf(id)).map(ActivityNewTaskOptions::label).orElse(String.valueOf(id));
    }

    /** The enabled accounts with a token whose owner is {@code user}. */
    static List<ClaudeCodeAccountDto> owned(List<ClaudeCodeAccountDto> all, String user) {
        if (user == null) {
            return List.of();
        }
        return all.stream().filter(a -> a.enabled() && a.tokenSet() && user.equals(a.owner())).toList();
    }

    Optional<ClaudeCodeAccountDto> find(String id) {
        return accounts.all().stream().filter(a -> a.id().equals(id)).findFirst();
    }

    private static String label(ClaudeCodeAccountDto a) {
        return a.name() + " · " + a.id();
    }

    private static String state(HttpRequest request, String field) {
        if (request == null || request.runActionRq() == null || request.runActionRq().componentState() == null) {
            return null;
        }
        var value = request.runActionRq().componentState().get(field);
        return value == null ? null : String.valueOf(value);
    }
}
