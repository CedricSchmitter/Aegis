# ADR-0031: Aegis shows the subscription sign-in and updates its CLI, but never signs in

Status: accepted and implemented. Date: 2026-12-28. Extends [ADR-0003](ADR-0003-bounded-ai-execution.md) and
[ADR-0014](ADR-0014-stale-job-notices.md).

## Context

The subscription fallback runs `claude -p` on the host with the owner's own CLI sign-in. That sign-in ends after a
while, and until now nobody noticed before runs failed as `AUTHENTICATION`. The CLI also decides which models the
family aliases reach ([ADR-0020](ADR-0020-household-model-families.md)), and it was only updated by hand over SSH.
The owner asked for a sign-in button and an update button.

## Decision

1. **No sign-in in Aegis.** Anthropic does not permit third-party applications to offer the Claude sign-in or to
   handle its credentials (Claude Code, "Legal and compliance", checked on 2026-12-28). The status page shows the
   command that starts Anthropic's own flow on the server instead.
2. **Two fixed maintenance operations in the host runner.** A request with `operation` is either `status` or
   `update`; it takes no arguments. `status` runs `claude --version` and `claude auth status` and passes on only the
   version, whether the CLI is signed in and when that ends; the account in the CLI's answer is dropped. `update` runs
   the official `claude update`.
3. **The update runs in the background of the runner**, at most one at a time and for at most ten minutes. The
   request returns at once and the status page polls, so a closed phone does not matter. The result is kept in the
   runner's memory only: after a restart the version speaks for itself. Every member may start it. Model calls continue
   meanwhile, because the CLI installs versions side by side and then switches a link.
4. **The runner may write the CLI's installation.** Its systemd unit opens `~/.local/bin`, `~/.local/share/claude`,
   `~/.local/state/claude` and `~/.cache/claude`. The CLI runs without tools, and `~/.claude` was already writable,
   so a compromised CLI process gains no new way to persist.
5. **Reminders follow the notice pattern.** The job health watch reads the sign-in at most once an hour and sends every
   active member an `AI_LOGIN_EXPIRING` notice 14 days before the end (`DUE`), 4 days before (`URGENT`, because the
   provider may end the sign-in up to three days before the reported date) and once per calendar week while signed out.
   The deduplication key holds stage and end date, so a renewed sign-in needs no incident to be closed. A state that
   cannot be read sends nothing.

## Consequences

- The Claude API catalog still changes only with a deployment; the update reaches new models of the subscription.
- A runner from before this decision rejects the operations; the status page then reports the CLI state as unreadable.
- Changes to the unit file have to be installed on the VM by hand, like the first setup.
