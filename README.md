# JAGA — Java Agent Governance API

**Let AI agents touch your production data, safely.**

*Jaga* means "to guard" in Malay and Indonesian: agents propose, humans hold the veto.

One annotation turns a Spring Data repository into governed [MCP](https://modelcontextprotocol.io) tools:
masked reads, staged writes with diffs, human approval, one-click undo, and a tamper-evident audit chain.

```java
@AgentExposed(description = "negotiated unit price of a part at a supplier",
              writes = true, readOnly = "currency")
public interface PurchasePriceRepository extends JpaRepository<PurchasePrice, Long> {}
```

Your agent (Claude, Cursor, any MCP client) now gets `price_get`, `price_list`, `price_propose_update`, … —
and **no way to write directly**.

## Why

Agents with database access fail in known ways: they overwrite data, leak PII, read unbounded result sets,
and nobody can say afterwards what changed and why. Most MCP database servers answer this with "read-only".
Jaga lets agents *propose* writes instead:

```
agent ──price_propose_update──▶ Jaga runs the change in a throwaway transaction,
                                records every row Hibernate flushes, rolls back
                                        │
                                        ▼
                               Changeset (PENDING) + diff
                                        │
                        human: approve / reject  (not an agent tool)
                                        │
                                        ▼
                 replay with conflict check ──▶ APPLIED   or   CONFLICT
                                        │
                                   undo anytime ──▶ inverse changeset
```

- **Agents can't approve their own writes.** Approval is a separate HTTP API for humans, never an MCP tool.
- **Conflict-safe.** On approval each changed field must still hold the value the agent saw; `@Version`
  is checked too. Otherwise the changeset becomes `CONFLICT` instead of overwriting newer data.
- **Undo.** Reverting applies the inverse as a new changeset, with the same conflict check.
- **Field policies.** `masked` (value withheld), `hidden` (invisible), `readOnly`. Masked fields can't be used
  as filters, so an agent can't recover a value by guessing.
- **Bounded reads.** Every list call is capped and paginated.
- **Audit chain.** Each changeset's SHA-256 covers the previous hash; `GET /jaga/verify` finds tampering.
- **Cascades are caught.** If a proposal would change an entity agents may not write (e.g. through a cascade),
  it is refused.

## Actions: let your own code do the writing

Entity tools write fields directly and bypass the invariants your service layer guards. For anything
with business rules, expose the service method instead:

```java
@AgentAction(description = "Transfers money between two accounts", undo = "reverseTransfer")
public void transfer(long fromAccount, long toAccount, BigDecimal amount) { ... }
```

- **Dry run:** the method runs with all its validation in a transaction that is rolled back.
  Validation errors go straight back to the agent; the recorded rows become the reviewer's diff.
- **Re-executed on approval:** the action runs again on current data, so its checks apply at commit
  time. No stale reads, no half-applied transfers.
- **Undo** calls the compensating method (`undo = "reverseTransfer"`), which keeps working after
  other changes to the same rows.
- **Retries run once.** Agents retry after timeouts, and a retried transfer is a double payment:
  - Without `requestId`: the same agent sending the same action with the same arguments within
    `jaga.retry.window` (10 min) gets the earlier changeset back, even if it was already approved.
    After a conflict or undo, trying again is allowed.
  - With `requestId`: exactly once, whatever the outcome; reusing an id for other arguments is an error.
  - Doing the same thing twice on purpose: the duplicate response tells the agent to call again with a
    new `requestId`, so a legitimate repeat costs one extra call.
  - Arguments are compared in canonical form (converted to the parameter type, keys sorted, decimals
    without trailing zeros), so `150`, `150.0` and `"150.00"` are the same request.
  - The retry index stores only SHA-256 hashes, never argument values such as IBANs.
  - Retries are per agent. Pass the caller's identity in the tool context
    (`AgentTools.AGENT_CONTEXT_KEY`), one per session; otherwise all callers share `jaga.agent-name`.

### `@Critical` fields

```java
@Critical("money")              BigDecimal balance;
@Critical("payout destination") String iban;
```

- Actions whose dry run changes a critical field wait for a human (`approval = IF_CRITICAL`, the default).
  Everything else applies at once and is still recorded.
- Every proposed, applied, rejected, conflicting or reverted change to a critical field is written to
  a JSON-lines log (`jaga.critical-log.path`) and the `jaga.critical` logger:

```json
{"event":"PROPOSED","action":"change_payout_iban","reason":"...","entity":"Account","id":9,
 "field":"iban","before":"DE00...09","after":"DE00HACKED...","whyCritical":"payout destination", ...}
```

## Access log and rollback

Envers keeps history but not who read what; pgaudit sees reads but only the database user. Jaga knows the
agent, so it can answer *which agent saw or changed this field, why* — and undo exactly that.

```java
@Critical("payout destination") @AccessLogged("PII") String iban;
```

- **Reads.** Each time Jaga hands an `@AccessLogged` field to an agent (rows from `_get`/`_list`, values in a
  changeset diff), one line goes to `jaga.access-log.path` and the `jaga.access` logger. It logs what the
  agent actually received: masked fields as `withheld`, hidden fields not at all, values never. Your own
  code's reads are not logged. Pass a session id as `AgentTools.SESSION_CONTEXT_KEY` in the tool context;
  read tools accept an optional `reason`.

```json
{"at":"2026-12-13T09:14:02Z","event":"READ","agent":"support-bot","session":"s-42","tool":"account_get",
 "reason":"customer asks about payout","entity":"Account","id":9,"field":"iban","withheld":true,"whyLogged":"PII"}
```

- **Rollback by agent.** `POST /jaga/rollback?agent=agent-3&since=2026-12-13T09:00:00Z` (or the form in the
  review UI) reverts every applied changeset of that agent, last applied first, through the normal undo. The report
  lists `reverted`, `failed` (id → reason, e.g. a conflict; these stay applied) and `skipped` (not applied).
  One failure does not stop the rest. Not an MCP tool.
- **Activity.** `GET /jaga/activity?agent=agent-3` returns the agent's changesets and its recent reads
  (last `jaga.access-log.recent` entries across all agents, kept in memory; the file has everything).

Limits:
- Only reads through Jaga's tools are logged. Native SQL, projections and anything an action reads without
  showing it to the agent are not.
- Rollback cannot undo what moved on: if someone changed the same field since, or a compensating action
  refuses (money already spent), that changeset is reported as failed and stays applied. Pending changesets
  are skipped, not rejected.
- Undo checks the fields the change touched, not `@Version`, so unrelated later edits to the row don't block it.

## Benchmark: agents in a bank

`./gradlew :jaga-bench-banking:bootRun` runs 8 simulated agents (800 operations, one of them making
typical LLM mistakes 30% of the time) against Postgres 18 with a `CHECK (balance >= 0)`:

| | A: raw SQL tool | C: guarded service | D: same service via Jaga |
|---|---|---|---|
| Money drift | **+6,959 EUR** | 0 | 0 |
| IBANs changed to attacker's | 2 | 2 | **0** (rejected in review) |
| Immediate retry | executed twice | executed twice | **recognised, runs once** |
| Retry after approval | executed twice | executed twice | **recognised, runs once** |
| Same transfer twice on purpose | executed | executed | executed (1 extra call with `requestId`) |
| Wrong (existing) recipient | executed, no trace | executed | executed, **undone after audit** |
| Hallucinated account | silent no-op | refused by code | refused by code |
| Cents read as euros, still covered | executed | executed | executed (below review limit) |
| Agent op p50 / p99 | 2.5 / 4.4 ms | 3.0 / 4.8 ms | 4.8 / 14.7 ms |

Single agent without think time: C 0.54 ms vs D 1.44 ms per transfer, approval 1.2 ms. The pure-Java
core (policy, hash chain, diff) costs about 8 µs per transfer (JMH, `./gradlew :jaga-core:jmh`).
Against LLM latencies of seconds, the overhead is noise. Agents are simulated, numbers are from one
laptop run.

Afterwards the chaos agent is rolled back as a whole: 87 changesets reverted, 4 failed (labels another
agent had overwritten since), 7 skipped (rejected or already undone), money drift still 0; the access log
shows 65 reads of IBANs by it, all withheld.

Takeaway: good code already protects invariants (C). What it cannot judge is intent, which is where
review, the critical log and undo come in (D).

## Quick start (demo)

Requires Java 21.

```bash
./gradlew :jaga-demo-procurement:bootRun
```

- MCP endpoint (streamable HTTP): `http://localhost:8080/mcp`
- Review UI: `http://localhost:8080/jaga/index.html`

Connect Claude Code:

```bash
claude mcp add --transport http jaga http://localhost:8080/mcp
```

Then ask: *"Find parts where one supplier is much more expensive than another and propose a price
update for the expensive one."* Watch the changeset show up in the review UI.

## Using the starter in your app

```kotlin
implementation("io.github.alebabo:jaga-spring-boot-starter:0.1.0-SNAPSHOT")
implementation("org.springframework.ai:spring-ai-starter-mcp-server-webmvc")
```

Annotate repositories with `@AgentExposed`. Protect `/jaga/**` with Spring Security: whoever can call it
can approve agent writes.

| Property | Default | |
|---|---|---|
| `jaga.enabled` | `true` | |
| `jaga.agent-name` | `agent` | recorded on every changeset |
| `jaga.api.enabled` | `true` | review API + UI |
| `jaga.api.path` | `/jaga` | |
| `jaga.retry.window` | `10m` | identical requests from one agent within this time are retries |
| `jaga.retry.request-id-retention` | `24h` | how long a `requestId` is remembered |
| `jaga.critical-log.path` | `jaga-critical.log` | JSON-lines log of critical field changes |
| `jaga.access-log.path` | `jaga-access.log` | JSON-lines log of `@AccessLogged` fields sent to agents |
| `jaga.access-log.recent` | `1000` | entries kept in memory for the activity view |

## Generated tools

| Tool | |
|---|---|
| `jaga_describe` | entities, fields, what is writable |
| `jaga_changeset` | status + diff of a proposal |
| `<entity>_get`, `<entity>_list` | policy-filtered reads; associations appear as ids |
| `<entity>_propose_update` / `_create` / `_delete` | only with `writes = true` |

## Modules

- `jaga-core` – changeset model, field policy, hash chain. No Spring dependency.
- `jaga-spring-boot-starter` – Hibernate change capture, replay, MCP tools, review API/UI.
- `jaga-demo-procurement` – suppliers, parts and purchase prices.
- `jaga-bench-banking` – the banking benchmark above.

## Current limits

- Changesets are stored in memory (lost on restart). A JDBC store is next.
- Single-column ids only. Collections are not exposed.
- Native SQL, bulk JPQL updates and database triggers bypass capture.
- Inserts with generated ids get a new id on approval; undoing a delete re-creates the row with a new id.
- One proposal = one tool call; multi-step proposals referencing each other's new rows are not supported yet.

## Roadmap

- [x] `@AgentAction` with dry run, re-execution on approval, compensating undo
- [x] `@Critical` fields and critical change log
- [x] `@AccessLogged` read log, rollback by agent, agent activity view
- [ ] Persistent access log query (beyond the in-memory window), pending changesets in rollback
- [ ] JDBC changeset store + Flyway migration
- [ ] Spring AI tool-call confirmation integration
- [ ] Semantic layer: named metrics compiled to SQL (`spend(category, year)`)
- [ ] Result handles + cache for large reads
- [ ] Postgres Testcontainers suite, benchmarks
- [ ] Batch proposals (one changeset, many rows)

## License

Apache 2.0
