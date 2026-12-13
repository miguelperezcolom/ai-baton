package io.mateu.baton.controlplane.infra.in.ui.pages.claudecode;

import io.mateu.baton.controlplane.application.out.query.dto.ClaudeCodeAccountDto;
import io.mateu.baton.controlplane.application.usecases.claudecode.CreateClaudeCodeAccountCommand;
import io.mateu.baton.controlplane.application.usecases.claudecode.CreateClaudeCodeAccountUseCase;
import io.mateu.baton.controlplane.application.usecases.claudecode.ReplaceClaudeCodeSecretCommand;
import io.mateu.baton.controlplane.application.usecases.claudecode.ReplaceClaudeCodeSecretCommand.Which;
import io.mateu.baton.controlplane.application.usecases.claudecode.ReplaceClaudeCodeSecretUseCase;
import io.mateu.baton.controlplane.application.usecases.claudecode.UpdateClaudeCodeAccountCommand;
import io.mateu.baton.controlplane.application.usecases.claudecode.UpdateClaudeCodeAccountUseCase;
import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodePermissionMode;
import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodeSettings;
import io.mateu.baton.controlplane.infra.in.ui.commons.crud.CatalogueEditor;
import io.mateu.uidl.annotations.Action;
import io.mateu.uidl.annotations.Colspan;
import io.mateu.uidl.annotations.Help;
import io.mateu.uidl.annotations.HiddenInCreate;
import io.mateu.uidl.annotations.HiddenInList;
import io.mateu.uidl.annotations.Multiline;
import io.mateu.uidl.annotations.ReadOnly;
import io.mateu.uidl.annotations.Section;
import io.mateu.uidl.annotations.Stereotype;
import io.mateu.uidl.annotations.Toolbar;
import io.mateu.uidl.data.FieldStereotype;
import io.mateu.uidl.data.Message;
import io.mateu.uidl.data.State;
import io.mateu.uidl.interfaces.HttpRequest;
import jakarta.validation.constraints.NotEmpty;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Service;

import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.GitHubAutopilot;
import java.util.Arrays;
import java.util.List;

/**
 * A person's Claude subscription, for {@code baton-claude-code} to run Claude Code with.
 *
 * <p>The token is the one {@code claude setup-token} prints. It is typed once, stored encrypted and
 * never shown back; an empty field keeps it. Lists (repositories, tools) are one entry per line.
 */
@Service
@Scope("prototype")
@RequiredArgsConstructor
public class ClaudeCodeAccountViewModel implements CatalogueEditor<ClaudeCodeAccountDto> {

    @Section("Account")
    @ReadOnly
    @HiddenInCreate
    String id;

    @HiddenInList
    @Help("Referenced by agents whose engine is Claude Code. Cannot be changed once created.")
    String newId;

    @NotEmpty
    String name;

    @NotEmpty
    @Help("The Baton user whose subscription this is: their username (or subject). Only they can "
            + "use it.")
    String owner;

    @Multiline
    @HiddenInList
    String description;

    @Section("Credentials")
    @ReadOnly
    @Help("Whether the OAuth token is stored. It is never shown, here or anywhere else.")
    String tokenStatus;

    @HiddenInList
    @Stereotype(FieldStereotype.password)
    @Help("On your own machine run `claude setup-token`, sign in with your Claude account (Pro or "
            + "Max) and paste the token it prints. It uses your plan, not the API. Leave empty to "
            + "keep the stored one.")
    String newToken;

    @ReadOnly
    @HiddenInList
    @Help("Whether a GitHub token is stored, to clone private repositories and push.")
    String githubTokenStatus;

    @HiddenInList
    @Stereotype(FieldStereotype.password)
    @Help("Optional. A fine-grained GitHub token for the repositories below. Leave empty to keep "
            + "the stored one.")
    String newGithubToken;

    @Section("Workspace")
    @Multiline
    @HiddenInList
    @Colspan(2)
    @Help("Git URLs, one per line, cloned into the workspace the first time it is used. The "
            + "workspace persists, like your own machine's disk.")
    String repositories;

    @Section("Behaviour")
    @HiddenInList
    @Help("opus, sonnet, haiku, fable or a full model name. Empty for Claude Code's default. A task "
            + "may ask for another: /task --model sonnet …")
    String model;

    @HiddenInList
    @Help("low, medium, high, xhigh or max. Empty for Claude Code's default. A task may ask for "
            + "another: /task --effort high …")
    String effort;

    @HiddenInList
    @Help("Nobody is at the keyboard to approve a tool, so what the mode and the allowed tools do "
            + "not cover is refused. 'Accept edits' edits files and runs only the allowed tools. "
            + "'Bypass permissions' runs anything: only when the container is the whole boundary.")
    ClaudeCodePermissionMode permissionMode = ClaudeCodePermissionMode.ACCEPT_EDITS;

    @Multiline
    @HiddenInList
    @Help("One per line, as Claude Code's --allowedTools takes them, e.g. Bash(git:*).")
    String allowedTools = String.join("\n", ClaudeCodeSettings.DEFAULT_ALLOWED_TOOLS);

    @Multiline
    @HiddenInList
    @Help("One per line: never allowed, whatever else says so.")
    String disallowedTools;

    @HiddenInList
    @Help("Empty for no limit.")
    Integer maxTurns;

    @HiddenInList
    @Help("A turn still running after this is stopped.")
    int timeoutMinutes = ClaudeCodeSettings.DEFAULT_TIMEOUT_MINUTES;

    @Multiline
    @HiddenInList
    @Colspan(2)
    @Help("Added to Claude Code's own system prompt on every turn. Optional.")
    String appendSystemPrompt;

    @HiddenInList
    @Help("Let a Baton service (a flow) use this account on your behalf. Off: only you.")
    boolean allowServiceCallers;

    @Section("Background tasks")
    @HiddenInList
    @Help("How many tasks run at once (1 to 10). Each runs in a git worktree of its own, on branch "
            + "baton/task-<id>; the rest wait in order.")
    int maxConcurrentTasks = ClaudeCodeSettings.DEFAULT_MAX_CONCURRENT_TASKS;

    @HiddenInList
    @Help("A task (/task in the chat) still running after this is stopped. At most 1440 (24 h).")
    int taskTimeoutMinutes = ClaudeCodeSettings.DEFAULT_TASK_TIMEOUT_MINUTES;

    @HiddenInList
    @Help("Told by email when a task ends. Needs the service's mail settings (BATON_SMTP_HOST).")
    String notifyEmail;

    @HiddenInList
    @Help("Told by a POST when a task ends: a Slack incoming webhook, an ntfy topic, your own URL.")
    String notifyUrl;

    @Multiline
    @HiddenInList
    @Help("What the webhook is told, one per line: QUEUED, STARTED, PROGRESS, NEEDS_INPUT, PAUSED, RESUMED, "
            + "DONE, FAILED, CANCELLED, INTERRUPTED. Empty: DONE, NEEDS_INPUT, FAILED and CANCELLED.")
    String notifyEvents;

    @Section("Remote Control, plugins and skills")
    @HiddenInList
    @Help("Keep a Remote Control session open, to watch and steer this Claude Code from claude.ai/code "
            + "or the Claude app. Sign in once first: /login in the chat of an agent on this account.")
    boolean remoteControl;

    @Multiline
    @HiddenInList
    @Help("Plugin marketplaces, one per line: owner/repo, a git URL or a marketplace.json URL.")
    String pluginMarketplaces;

    @Multiline
    @HiddenInList
    @Help("Plugins to install, one per line, as name@marketplace. Installed before the next turn.")
    String plugins;

    @Multiline
    @HiddenInList
    @Colspan(2)
    @Help("Git repositories of skills, one per line: each directory with a SKILL.md becomes a personal skill.")
    String skills;

    @Section("GitHub autopilot")
    @Multiline
    @HiddenInList
    @Help("GitHub repositories it looks after, one per line, as owner/repo. Point each one's webhook "
            + "(issues, issue comments, pull requests, reviews, pushes) at /webhooks/github/autopilot/{this account}. "
            + "Empty: off.")
    String githubRepositories;

    @Multiline
    @HiddenInList
    @Help("GitHub logins whose labels, comments, reviews and pushed specs it acts on, one per line. "
            + "Anyone else is ignored.")
    String githubAuthors;

    @HiddenInList
    @Help("The label that asks for a triage. Default: baton.")
    String triageLabel;

    @HiddenInList
    @Help("The label that asks for a fix: a branch and a pull request. Default: baton:implement.")
    String fixLabel;

    @HiddenInList
    @Help("Model for triage: cheap and quick. Default: haiku.")
    String triageModel;

    @HiddenInList
    @Help("Effort for triage. Default: low.")
    String triageEffort;

    @HiddenInList
    @Help("Model for the plan made before implementing an issue or a spec: strong. Default: opus. "
            + "'none' skips planning.")
    String planModel;

    @HiddenInList
    @Help("Effort for the plan. Default: high.")
    String planEffort;

    @HiddenInList
    @Help("Wait for an author's approval of the plan (a comment: ok, approve, lgtm…) before implementing. "
            + "Any other comment on the plan has it revised.")
    boolean approvePlan;

    @HiddenInList
    @Help("Model for implementing issues and specs: a branch and a pull request. Default: sonnet.")
    String fixModel;

    @HiddenInList
    @Help("Effort for the implementation. Default: medium.")
    String fixEffort;

    @HiddenInList
    @Help("Files pushed to the default branch under this directory are specs to implement. Default: specs/.")
    String specsPath;

    @Section("Status")
    boolean enabled;

    final CreateClaudeCodeAccountUseCase createUseCase;
    final UpdateClaudeCodeAccountUseCase updateUseCase;
    final ReplaceClaudeCodeSecretUseCase replaceSecretUseCase;

    @Override
    public String create(HttpRequest httpRequest) {
        var created = createUseCase.handle(new CreateClaudeCodeAccountCommand(newId, name, owner,
                description, settings()));
        id = created;
        storeTypedSecrets();
        return created;
    }

    @Override
    public void save(HttpRequest httpRequest) {
        updateUseCase.handle(new UpdateClaudeCodeAccountCommand(id, name, owner, description,
                settings(), enabled));
        storeTypedSecrets();
    }

    @Toolbar
    @Action(confirmationRequired = true,
            confirmationTitle = "Remove the stored GitHub token?",
            confirmationMessage = "Claude Code will no longer be able to clone private repositories or push.")
    public Object removeGithubToken(HttpRequest httpRequest) {
        replaceSecretUseCase.handle(new ReplaceClaudeCodeSecretCommand(id, Which.GITHUB_TOKEN, null));
        githubTokenStatus = "missing";
        return List.of(new Message("GitHub token removed"), new State(this));
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public ClaudeCodeAccountViewModel load(ClaudeCodeAccountDto dto) {
        id = dto.id();
        newId = dto.id();
        name = dto.name();
        owner = dto.owner();
        description = dto.description();
        var s = dto.settings();
        repositories = String.join("\n", s.repositories());
        model = s.model();
        effort = s.effort();
        maxConcurrentTasks = s.maxConcurrentTasks();
        permissionMode = s.permissionMode();
        allowedTools = String.join("\n", s.allowedTools());
        disallowedTools = String.join("\n", s.disallowedTools());
        maxTurns = s.maxTurns();
        timeoutMinutes = s.timeoutMinutes();
        appendSystemPrompt = s.appendSystemPrompt();
        allowServiceCallers = s.allowServiceCallers();
        taskTimeoutMinutes = s.taskTimeoutMinutes();
        notifyEmail = s.notifyEmail();
        notifyUrl = s.notifyUrl();
        notifyEvents = String.join("\n", s.notifyEvents());
        remoteControl = s.remoteControl();
        pluginMarketplaces = String.join("\n", s.pluginMarketplaces());
        plugins = String.join("\n", s.plugins());
        skills = String.join("\n", s.skills());
        var g = s.github();
        githubRepositories = String.join("\n", g.repositories());
        githubAuthors = String.join("\n", g.authors());
        triageLabel = g.triageLabel();
        fixLabel = g.fixLabel();
        triageModel = g.triageModel();
        triageEffort = g.triageEffort();
        fixModel = g.fixModel();
        fixEffort = g.fixEffort();
        planModel = g.planModel();
        planEffort = g.planEffort();
        approvePlan = g.approvePlan();
        specsPath = g.specsPath();
        tokenStatus = dto.tokenSet() ? "set" : "missing";
        githubTokenStatus = dto.githubTokenSet() ? "set" : "missing";
        newToken = null;
        newGithubToken = null;
        enabled = dto.enabled();
        return this;
    }

    /** Typed on purpose; an empty field keeps what is stored. */
    private void storeTypedSecrets() {
        if (newToken != null && !newToken.isBlank()) {
            replaceSecretUseCase.handle(new ReplaceClaudeCodeSecretCommand(id, Which.TOKEN, newToken));
            newToken = null;
            tokenStatus = "set";
        }
        if (newGithubToken != null && !newGithubToken.isBlank()) {
            replaceSecretUseCase.handle(new ReplaceClaudeCodeSecretCommand(id, Which.GITHUB_TOKEN,
                    newGithubToken));
            newGithubToken = null;
            githubTokenStatus = "set";
        }
    }

    private ClaudeCodeSettings settings() {
        return new ClaudeCodeSettings(lines(repositories), model, permissionMode, lines(allowedTools),
                lines(disallowedTools), maxTurns, timeoutMinutes, appendSystemPrompt,
                allowServiceCallers, taskTimeoutMinutes, notifyEmail, notifyUrl, remoteControl,
                lines(pluginMarketplaces), lines(plugins), lines(skills), effort, maxConcurrentTasks,
                lines(notifyEvents), new GitHubAutopilot(lines(githubRepositories), lines(githubAuthors),
                triageLabel, fixLabel, specsPath, triageModel, triageEffort, fixModel, fixEffort, planModel, planEffort,
                approvePlan));
    }

    static List<String> lines(String text) {
        return text == null || text.isBlank() ? List.of()
                : Arrays.stream(text.split("\\R")).map(String::trim).filter(l -> !l.isEmpty()).toList();
    }

    @Override
    public String toString() {
        return id != null ? name : "New Claude Code account";
    }
}
