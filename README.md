# Vetum

**Let AI agents touch your production data, safely.**

*Vetum* (veto + TUM): agents propose, humans hold the veto.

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
Vetum lets agents *propose* writes instead:

```
agent ──price_propose_update──▶ Vetum runs the change in a throwaway transaction,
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
- **Audit chain.** Each changeset's SHA-256 covers the previous hash; `GET /vetum/verify` finds tampering.
- **Cascades are caught.** If a proposal would change an entity agents may not write (e.g. through a cascade),
  it is refused.

## Quick start (demo)

Requires Java 21.

```bash
./gradlew :vetum-demo-procurement:bootRun
```

- MCP endpoint (streamable HTTP): `http://localhost:8080/mcp`
- Review UI: `http://localhost:8080/vetum/index.html`

Connect Claude Code:

```bash
claude mcp add --transport http vetum http://localhost:8080/mcp
```

Then ask: *"Find parts where one supplier is much more expensive than another and propose a price
update for the expensive one."* Watch the changeset show up in the review UI.

## Using the starter in your app

```kotlin
implementation("io.github.alebabo:vetum-spring-boot-starter:0.1.0-SNAPSHOT")
implementation("org.springframework.ai:spring-ai-starter-mcp-server-webmvc")
```

Annotate repositories with `@AgentExposed`. Protect `/vetum/**` with Spring Security: whoever can call it
can approve agent writes.

| Property | Default | |
|---|---|---|
| `vetum.enabled` | `true` | |
| `vetum.agent-name` | `agent` | recorded on every changeset |
| `vetum.api.enabled` | `true` | review API + UI |
| `vetum.api.path` | `/vetum` | |

## Generated tools

| Tool | |
|---|---|
| `vetum_describe` | entities, fields, what is writable |
| `vetum_changeset` | status + diff of a proposal |
| `<entity>_get`, `<entity>_list` | policy-filtered reads; associations appear as ids |
| `<entity>_propose_update` / `_create` / `_delete` | only with `writes = true` |

## Modules

- `vetum-core` – changeset model, field policy, hash chain. No Spring dependency.
- `vetum-spring-boot-starter` – Hibernate change capture, replay, MCP tools, review API/UI.
- `vetum-demo-procurement` – suppliers, parts and purchase prices.

## Current limits

- Changesets are stored in memory (lost on restart). A JDBC store is next.
- Single-column ids only. Collections are not exposed.
- Native SQL, bulk JPQL updates and database triggers bypass capture.
- Inserts with generated ids get a new id on approval; undoing a delete re-creates the row with a new id.
- One proposal = one tool call; multi-step proposals referencing each other's new rows are not supported yet.

## Roadmap

- [ ] JDBC changeset store + Flyway migration
- [ ] Spring AI tool-call confirmation integration
- [ ] Semantic layer: named metrics compiled to SQL (`spend(category, year)`)
- [ ] Result handles + cache for large reads
- [ ] Postgres Testcontainers suite, benchmarks
- [ ] Batch proposals (one changeset, many rows)

## License

Apache 2.0
