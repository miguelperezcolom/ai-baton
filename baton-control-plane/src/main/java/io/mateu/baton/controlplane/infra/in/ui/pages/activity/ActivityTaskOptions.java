package io.mateu.baton.controlplane.infra.in.ui.pages.activity;

import io.mateu.baton.controlplane.infra.out.claudecode.ClaudeCodeActivityClient;
import io.mateu.baton.controlplane.infra.out.claudecode.ClaudeCodeActivityClient.TaskView;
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

/**
 * The tasks the Activity page's task picker offers. Searched each time the picker opens, so a task
 * that started after the page was opened is there (options handed with the form would be the ones
 * of the first load). Same person, same token, same view (theirs or, with "All agents", everyone's)
 * as the summary.
 */
@Service
@RequiredArgsConstructor
public class ActivityTaskOptions implements LookupOptionsSupplier, LookupLabelSupplier {

    final ClaudeCodeActivityClient client;

    @Override
    public ListingData<Option> search(String fieldName, String searchText, Pageable pageable, HttpRequest request) {
        var all = request.runActionRq() != null && request.runActionRq().componentState() != null
                && Boolean.TRUE.equals(request.runActionRq().componentState().get("allAgents"));
        List<TaskView> tasks;
        try {
            var activity = client.activity(all, ActivityPage.bearer(request));
            tasks = ActivityPage.ordered(activity.tasks());
        } catch (ClaudeCodeActivityClient.RefusedException e) {
            tasks = List.of();
        }
        var text = searchText == null ? "" : searchText.toLowerCase(Locale.ROOT);
        return ListingData.of(tasks.stream()
                .map(t -> new Option(ActivityPage.key(t), label(t, all)))
                .filter(o -> text.isBlank() || o.label().toLowerCase(Locale.ROOT).contains(text))
                .toList());
    }

    @Override
    public String label(String fieldName, Object id, HttpRequest request) {
        if (id == null) {
            return "";
        }
        var key = String.valueOf(id);
        var slash = key.indexOf('/');
        if (slash < 0) {
            return key;
        }
        try {
            return label(client.task(key.substring(0, slash), key.substring(slash + 1), ActivityPage.bearer(request)),
                    false);
        } catch (ClaudeCodeActivityClient.RefusedException e) {
            return key;
        }
    }

    static String label(TaskView t, boolean all) {
        return (t.needsInput() ? "❓ " : "") + t.title() + " · " + t.id() + " · " + ActivityPage.stateLabel(t)
                + (all ? " · " + t.owner() : "");
    }
}
