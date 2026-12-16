# Concepts

## Changesets

Every write an agent asks for becomes a **changeset**: the list of row changes it causes, who asked,
why, and what happened to it.

```
                   ┌──────────── approve ───────────┐
                   │                                ▼
 agent ── propose ─┴─▶ PENDING ── reject ──▶ REJECTED     APPLIED ── revert ──▶ REVERTED
                          │                                  ▲
                          └── approve, but data moved on ──▶ CONFLICT
```

| Status | Meaning |
|---|---|
| `PENDING` | Dry run done, waiting for a human. Nothing written. |
| `APPLIED` | Written. Either approved, or an action that needed no approval. |
| `REJECTED` | A human said no. Nothing written. |
| `CONFLICT` | Approved, but could not be applied: the data changed in between, or the action's own checks refused. Nothing written. |
| `REVERTED` | Was applied, then undone by a later changeset (`revertOf` points back). |

Approve, reject, revert and rollback are **never MCP tools**. Agents can propose and look at
changesets (`jaga_changeset`), nothing more.

## Dry run

A proposal runs in its own transaction (`REQUIRES_NEW`) that is always rolled back. While it runs,
Hibernate event listeners record every insert, update and delete that gets flushed, with the values
before and after. The recording becomes the changeset; the database is untouched.

This works the same for row tools and for actions, and it catches side effects your code has, for
example cascades. If a proposal would change an entity agents may not write, it is refused.

## Row tools vs. actions

| | Row tools (`_propose_update` …) | Actions (`@AgentAction`) |
|---|---|---|
| What the agent sends | field values | method arguments |
| Validation | field policy only | your service code, all of it |
| On approval | the recorded row changes are replayed, with a conflict check | the method runs again on current data |
| Undo | inverse row changes | the `undo` method if there is one, else inverse row changes |
| Approval | always | `ALWAYS`, `IF_CRITICAL` (default) or `NEVER` |

Use row tools for plain reference data (names, descriptions, categories). Use actions for anything with
business rules, such as money or stock.

## Conflicts

- **Row changesets.** On approval, every field the agent changed must still hold the value the agent
  saw, and `@Version` must still match. Otherwise the changeset becomes `CONFLICT` instead of
  overwriting newer data.
- **Actions.** On approval the method runs again. If its checks fail now (the balance is no longer
  enough), the changeset becomes `CONFLICT` with the exception message as the note.
- **Undo.** The fields the original change touched must still hold what it set. `@Version` is not
  checked, so unrelated later edits to the row don't block an undo.

## Approval for actions

| `approval` | Waits for a human |
|---|---|
| `ALWAYS` | every call |
| `IF_CRITICAL` (default) | only if the dry run changes a `@Critical` field |
| `NEVER` | never; applied at once, still recorded |

Applied-at-once actions are stored directly as `APPLIED`, so a reviewer never sees them as pending.

## Retries

Agents repeat calls after timeouts and unclear errors. For a transfer, that is a double payment.
JAGA recognises repeats of actions:

- **Without `requestId`:** the same agent sending the same action with the same arguments within
  `jaga.retry.window` (default 10 minutes) gets the earlier changeset back, marked as a duplicate. This
  holds even if the earlier one was already approved. After `CONFLICT` or `REVERTED`, trying again is
  allowed.
- **With `requestId`:** exactly once per agent and id, whatever happened to the first call
  (kept for `jaga.retry.request-id-retention`, default 24h). Reusing an id with other arguments is an
  error.
- **On purpose twice:** the duplicate response tells the agent to call again with a new `requestId`.
- **Canonical arguments:** values are converted to the parameter types, keys sorted, trailing zeros of
  decimals dropped. `150`, `150.0` and `"150.00"` are the same request.
- A request is reserved before it runs, so two identical calls arriving at the same moment run once.
- The index stores only SHA-256 hashes, never argument values.

Retries are per agent. See [agent identity](#agent-identity).

## `@Critical` fields

`@Critical("why")` on an entity field does two things:

1. Actions with `IF_CRITICAL` that change it wait for a human.
2. Each event of a changeset touching it (`PROPOSED`, `APPLIED`, `REJECTED`, `CONFLICT`, `REVERTED`)
   writes one line per field to the critical change log, with before and after values.

## `@AccessLogged` fields

`@AccessLogged("why")` logs reads, not writes. A line is written each time JAGA hands the field to an
agent:

- rows returned by `_get` and `_list`,
- values shown in a changeset diff (from proposals, actions and `jaga_changeset`).

Masked fields are logged with `withheld: true` (the agent learned the row exists, not the value).
Hidden fields are not logged, since the agent never sees them. Values are never written to the log.

Reads by your own code are not logged, and neither is data an action reads without showing it to the
agent.

## Rollback by agent

`POST /jaga/rollback?agent=…&since=…` undoes everything one agent applied, through the same revert as a
single undo:

- in reverse order of application (last applied, first undone),
- a failure (conflict, refused compensation) is reported and the rest continue,
- changesets that were never applied are listed as skipped.

What has moved on cannot be undone: if money was already transferred onward, the compensating action
refuses and the changeset stays applied. The report says which ones.

## Audit hash chain

Each changeset's SHA-256 hash covers the previous changeset's hash, the action call (if any) and its
changes. Editing or deleting a stored changeset breaks every hash after it. `GET /jaga/verify` checks
the chain and returns the first broken index.

The chain covers what was proposed, not later status changes. It protects against tampering with the
store, not against someone who can rewrite the whole store and recompute all hashes.

## Agent identity

Changesets, retries, the access log and rollback are all per agent. The agent comes from the tool
context:

```java
chatClient.prompt(userMessage)
        .toolContext(Map.of(
                AgentTools.AGENT_CONTEXT_KEY, "support-bot",     // "jaga.agent"
                AgentTools.SESSION_CONTEXT_KEY, sessionId))      // "jaga.session"
        .call();
```

Without it, all calls are recorded as `jaga.agent-name` (default `agent`). Through the MCP server,
Spring AI does not fill these keys, so every MCP client shares that one name. Run one server per agent,
or set the keys where you build the tool context.
