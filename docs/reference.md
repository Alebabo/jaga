# Reference

## Annotations

All in `io.github.alebabo.jaga.core`.

### `@AgentExposed` (on a Spring Data repository)

| Attribute | Default | |
|---|---|---|
| `name` | entity name in snake_case | tool prefix: `name_get`, `name_list`, … |
| `description` | `""` | what the entity means; agents read it |
| `writes` | `false` | adds `_propose_update`, `_propose_create`, `_propose_delete` |
| `masked` | `{}` | fields returned as `"***"`; can't be used as filters or written |
| `hidden` | `{}` | fields agents can neither see nor write |
| `readOnly` | `{}` | fields agents see but can't change |
| `maxResults` | `50` | upper bound for one `_list` call |

### `@AgentAction` (on a public method of a Spring bean)

| Attribute | Default | |
|---|---|---|
| `name` | method name in snake_case | tool name |
| `description` | required | what the action does, written for the agent |
| `approval` | `IF_CRITICAL` | `ALWAYS`, `IF_CRITICAL` or `NEVER` (see [concepts](concepts.md#approval-for-actions)) |
| `undo` | `""` | name of a compensating method on the same bean with the same parameters |

The call goes through the Spring proxy, so `@Transactional` and other aspects on the method apply.

### `@Critical(value)` (on an entity field)

`value`: why the field is critical, e.g. `"money"`. Written to the critical change log.

### `@AccessLogged(value)` (on an entity field)

`value`: why reads are logged, e.g. `"PII"`. Written to the access log.

## Configuration

| Property | Default | |
|---|---|---|
| `jaga.enabled` | `true` | switch the starter off |
| `jaga.agent-name` | `agent` | agent name when the tool context has none |
| `jaga.api.enabled` | `true` | review REST API and UI |
| `jaga.api.path` | `/jaga` | base path of the REST API |
| `jaga.retry.window` | `10m` | identical action calls from one agent within this time are retries |
| `jaga.retry.request-id-retention` | `24h` | how long a `requestId` is remembered |
| `jaga.critical-log.path` | `jaga-critical.log` | JSON-lines log of critical field changes |
| `jaga.access-log.path` | `jaga-access.log` | JSON-lines log of agent reads |
| `jaga.access-log.recent` | `1000` | reads kept in memory for `/jaga/activity` (all agents together) |

Loggers: `jaga.critical` and `jaga.access` receive the same lines as the files.

## MCP tools

| Tool | When | Input |
|---|---|---|
| `jaga_describe` | always | none. Returns entities, fields, which are masked and writable. |
| `jaga_changeset` | always | `id`. Returns status and diff of a changeset. |
| `<entity>_get` | `@AgentExposed` | `id`, optional `reason` |
| `<entity>_list` | `@AgentExposed` | optional `filters` (field → exact value), `limit`, `offset`, `reason` |
| `<entity>_propose_update` | `writes = true` | `id`, `changes` (field → value), `reason` |
| `<entity>_propose_create` | `writes = true` | `values`, `reason` |
| `<entity>_propose_delete` | `writes = true` | `id`, `reason` |
| `<action>` | `@AgentAction` | the method's parameters, `reason`, optional `requestId` |

Write tools answer with:

```json
{"changesetId": "…", "status": "PENDING", "diff": "…",
 "next": "A human reviews this changeset. You cannot approve it yourself; check back with jaga_changeset."}
```

A repeated action call additionally carries `"duplicate": true` and a note on how to repeat on
purpose. Refusals (policy violations, validation errors from your code, unknown ids) come back as
`{"error": "…"}` so the agent can correct itself.

The tools are registered as a Spring AI `ToolCallbackProvider` bean (`AgentTools`), so they also work
with an in-process `ChatClient`, not only the MCP server.

## REST API

Base path `jaga.api.path` (default `/jaga`). Protect it; see [security](security.md).

| Method and path | |
|---|---|
| `GET /changesets` | all changesets, newest first |
| `GET /changesets/{id}` | one changeset with reviewer diff |
| `POST /changesets/{id}/approve` | apply a pending changeset (or mark it `CONFLICT`) |
| `POST /changesets/{id}/reject` | body `{"note": "…"}`, optional |
| `POST /changesets/{id}/revert` | undo an applied changeset; returns the revert changeset |
| `POST /rollback?agent=…&since=…` | undo everything an agent applied since an ISO-8601 instant (all if omitted) |
| `GET /activity?agent=…` | an agent's changesets and its recent logged reads |
| `GET /verify` | `{"intact": true}` or `{"intact": false, "firstBrokenIndex": n}` |

Rollback report:

```json
{"agent": "agent-3", "since": null,
 "reverted": ["…", "…"],
 "failed": {"…": "Account#9.label is now 'x', expected 'y'"},
 "skipped": ["…"]}
```

The review UI is served at `<path>/index.html`.

## Java API

Inject `io.github.alebabo.jaga.spring.Jaga`:

| Method | |
|---|---|
| `propose(agent, reason, Consumer<EntityManager>)` | dry-run arbitrary JPA work and store it as a pending changeset |
| `proposeAction(agent, reason, action, args, requestId)` | what an action tool call does |
| `approve(id)`, `reject(id, note)`, `revert(id)` | review operations |
| `rollback(agent, since)` | undo an agent's applied changesets |
| `pending()`, `all()`, `byAgent(agent)`, `get(id)` | queries |
| `verify()` | index of the first broken hash, or -1 |
| `diff(changeset)` | reviewer view of the changes, without masking |

## Log formats

Critical change log, one line per critical field per event:

```json
{"at":"2026-12-13T09:14:02Z","event":"PROPOSED","changesetId":"…","changesetHash":"…","agent":"bank-agent",
 "action":"change_payout_iban","reason":"customer request","entity":"Account","id":9,"field":"iban",
 "before":"DE89…3000","after":"DE44…0000","whyCritical":"payout destination"}
```

Events: `PROPOSED`, `APPLIED`, `REJECTED`, `CONFLICT`, `REVERTED`.

Access log, one line per `@AccessLogged` field per row handed to an agent:

```json
{"at":"2026-12-13T09:14:02Z","event":"READ","agent":"support-bot","session":"s-42","tool":"account_get",
 "reason":"customer asks about payout","entity":"Account","id":9,"field":"iban","withheld":true,
 "whyLogged":"PII"}
```

The critical change log contains values, including those of masked fields; store it like the data
itself. The access log never contains values.

## Extension points

Define your own bean to replace the default:

| Bean | Default | |
|---|---|---|
| `ChangesetStore` | `InMemoryChangesetStore` | where changesets live; must keep insertion order |
| `CriticalChangeLog` | JSON lines file | e.g. send to a SIEM |
| `AccessLog` | JSON lines file + in-memory buffer | e.g. write to a table |
