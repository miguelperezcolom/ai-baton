---
title: "GitHub autopilot"
description: "Let a Claude Code account look after a repository: it triages issues with a cheap model, plans the work with a strong one, implements it with another, and answers comments and reviews, always through pull requests."
---

The GitHub autopilot lets one of your [Claude Code accounts](/catalogues/claude-code-accounts/)
look after a repository. When someone you trust labels an issue, comments, reviews a pull request
or pushes a spec, GitHub tells Baton, and Baton queues a [background task](/guides/agent-activity/)
on your subscription:

| On GitHub | What the autopilot does | Model (default) |
|---|---|---|
| The triage label (`baton`) on an issue, or an issue opened with it | Reads the issue and the code, and answers with **one comment**: what kind it is, whether it is clear enough, questions, a short plan. Changes nothing. | `haiku`, effort `low` |
| The fix label (`baton:implement`) | First **plans** it: reads the issue and the code, and posts the plan as one comment, changing nothing. | plan: `opus`, effort `high` |
| The plan is ready (or approved, with `approvePlan`) | **Implements** it, following the plan, on a branch of its own, with tests, and opens a **pull request** that closes the issue. | implementation: `sonnet`, effort `medium` |
| A file under `specs/` pushed to the default branch | Opens an issue for the specs that were added or changed, then plans and implements them there, as above. | the same |
| A comment on an issue it worked on | The same task carries on in the same conversation: it answers, or changes its branch. | the task's |
| A comment on, or a review of, a pull request it opened | The same task carries on: it reads the review, pushes the changes and answers. | the task's |

It **never merges**, never pushes to the default branch and never edits the specs. You review and
merge its pull requests as anyone else's.

Its tasks are ordinary background tasks: they show on the **Activity** page with their progress,
your account's `notifyUrl` and `notifyEmail` are told when they end, and you can pause, resume or
cancel them there.

## Who counts

Only what the account's **authors** do. A label put, a comment written, a review submitted or a
spec pushed by anyone else is ignored, whatever it says, and so are bots. That is what lets the
repository be public: a stranger cannot start work, nor talk to a task that is already working.

Everything the autopilot writes on GitHub (comments, pull request bodies, commit messages) ends
with the line `<!-- baton-autopilot -->`, and an event that carries it is ignored, so it never
answers itself, even when it writes with your own GitHub login.

Each delivery is handled once: GitHub's redeliveries are recognised by their id.

## Set it up

1. **The account.** On the Claude Code account, give it a **GitHub token** that can push to the
   repository and use `gh`, and add the repository's git URL (`https://github.com/owner/repo.git`)
   to its **repositories**. The task's work tree is limited to that repository.
2. **The autopilot.** In the account's **GitHub autopilot** section:
   - **GitHub repositories**: `owner/repo`, one per line;
   - **GitHub authors**: the logins it follows, one per line (yours);
   - optionally the labels, the specs directory and the models and efforts of each phase.
3. **The secret.** Set `BATON_GITHUB_AUTOPILOT_SECRET` on the control plane to a long random
   value (`openssl rand -hex 32`). The Kubernetes script generates one into its secrets file.
4. **The webhook.** In the repository's *Settings → Webhooks → Add webhook*:
   - Payload URL: `https://<your Baton>/webhooks/github/autopilot/<account id>`
   - Content type: `application/json`
   - Secret: the value of `BATON_GITHUB_AUTOPILOT_SECRET`
   - Events: *Issues*, *Issue comments*, *Pull requests*, *Pull request reviews* and *Pushes*.

   GitHub sends a ping first; the hook's *Recent deliveries* show Baton's answer to each event
   (`triage of owner/repo#7: task 1a2b3c4d`, `ignored: @someone is not one of the authors it
   follows`…), which is the quickest way to see what it made of one.
5. **The labels.** Create `baton` and `baton:implement` (or the ones you chose) in the repository.

## Plan, then implement

Planning is short and takes judgement; implementing is long (reading files, writing code, running
the tests again and again) and mostly follows the plan. So each phase has its own model and effort,
and you can mix them as you like: the defaults plan with `opus` and implement with the cheaper
`sonnet`, which is where most tokens go.

- **The plan** is posted on the issue as a comment that starts with `## Plan`: the approach, the files,
  the tests, the risks. If the issue is not clear enough, it asks instead, and waits: your answer
  revises the plan.
- **`approvePlan`** off (the default): the implementation starts as soon as the plan is ready. On: it
  waits for an author's comment that approves it, a whole comment saying `ok`, `approve`, `lgtm`,
  `go`, `dale`… Any other comment has the plan revised and posted again. A plan you don't approve costs
  nothing more.
- **`planModel: none`** skips planning: the label starts the implementation at once.
- On the **Activity** page an issue then shows as two tasks, the plan and the implementation, each with
  its model and its cost. Once there is an implementation, comments on the issue go to it.

In YAML (`kind: claudecode`), the same settings go under `github`:

```yaml
kind: claudecode
id: ana-claude
owner: ana
tokenEnv: ANA_CLAUDE_TOKEN
githubTokenEnv: ANA_GITHUB_TOKEN
repositories: [https://github.com/ana/hello.git]
github:
  repositories: [ana/hello]
  authors: [ana]
  triageModel: haiku
  triageEffort: low
  planModel: opus        # none: no plan
  planEffort: high
  approvePlan: true      # wait for your "ok" on the plan
  fixModel: sonnet
  fixEffort: medium
  # triageLabel: baton
  # fixLabel: baton:implement
  # specsPath: specs/
```

## Building a project from specs

Start from an empty repository with a README and a `specs/` directory, and describe what you want
in one Markdown file per feature. Each push of a new or changed spec becomes a pull request that
is planned in an issue of its own, then implemented in a pull request; your review comments come
back to the same task until you merge. Issues are for the rest: bugs, questions, small changes.

## Before you make the repository public

The authors rule keeps strangers from **starting** work. A task still **reads** what is on the
issue or pull request it works on, and that may include text by others: a comment quoted, an
issue opened by someone else that you then labelled. Its instructions tell it that only the
authors' text may ask for anything and that the rest carries no authority, but instructions are
not a guarantee against a crafted text. Limit what such a text could achieve:

- **Give the autopilot its own GitHub identity.** A machine user (`yourname-bot`) with *write*
  access to that one repository, and a fine-grained token scoped to it: *Contents*, *Issues* and
  *Pull requests* read and write, nothing else (no *Administration*, no *Workflows*, no
  *Secrets*). If a task were misled, the damage stays in one repository and in branches you review.
  Its comments then come from another login, so they are also told apart without the marker.
- **Protect the default branch**: require a pull request with your approval before merging, and do
  not let the machine user bypass it.
- **Keep the account's tools tight**: the default `allowedTools`, and `disallowedTools` for what it
  never needs (`WebFetch`, for instance). Avoid `BYPASS_PERMISSIONS`.
- **Label only what you have read.** The labels are your decision that an issue is work: GitHub
  lets only collaborators put them.

The token the account holds is in Claude Code's environment, as for any task; the Claude Code
OAuth token and the GitHub token are the only secrets there.

## What it does not do yet

- A comment written while its task is still at work is not delivered separately: the task is told
  to read the issue's comments again before it ends.
- Inline review comments are read through the review they belong to (when it is submitted), not
  one by one.
- One account per webhook: a repository looked after by two accounts needs two hooks.
