---
title: "Routes and budgets"
description: "The routes and budgets catalogues. How they behave is in the routing guide."
---

## Routes catalogue

A rule that picks the agent for a prompt: `priority`, the optional conditions `role`, `tenant`,
`locale`, `routePrefix` and `channel`, the `targetAgentId` (YAML: `targetAgent`), input and output
guardrail agents, and `guardrailFailure` (`CLOSED` or `OPEN`). See [Routes, guardrails and budgets](/guides/routing-guardrails-budgets/).


## Budgets catalogue

A token cap: `scope` (`AGENT`, `LLM`, `USER` or `TENANT`), `subjectId` (YAML: `subject`), `period`
(`DAY` or `MONTH`, UTC) and `limitTokens`. See [Routes, guardrails and budgets](/guides/routing-guardrails-budgets/).


How routes match, how guardrails run and how budgets are counted: [Routes, guardrails and budgets](/guides/routing-guardrails-budgets/).
