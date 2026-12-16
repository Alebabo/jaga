# Architecture

## Modules

| Module | Depends on | |
|---|---|---|
| `jaga-core` | nothing but the JDK | changeset model, field policy, hash chain, diff rendering, annotations, log interfaces |
| `jaga-spring-boot-starter` | core, Spring Boot, Spring Data JPA, Spring AI | change capture, replay, MCP tools, review API and UI |
| `jaga-demo-procurement` | starter | demo app: suppliers, parts, purchase prices (H2) |
| `jaga-bench-banking` | starter | benchmark: simulated agents against embedded Postgres |

## Starter components

```
 MCP client / ChatClient
          │ tool call (+ ToolContext: agent, session)
          ▼
     AgentTools ──────────────▶ AccessAudit ──▶ AccessLog
          │                                         (reads handed to the agent)
          ▼
        Jaga ──── RetryGuard            (actions: recognise repeats)
          │
          ├── dryRun ──▶ ChangeCapture   (Hibernate listeners, ThreadLocal recording,
          │                               REQUIRES_NEW transaction, rolled back)
          ├── AgentActions               (finds @AgentAction beans, converts arguments,
          │                               invokes through the proxy)
          ├── CriticalFields ──▶ CriticalChangeLog
          ├── ChangeApplier              (replays row changes and their inverse,
          │                               with conflict check)
          └── ChangesetStore             (append-only, hash chain)

     JagaController  ──▶ Jaga           (approve, reject, revert, rollback, verify)
```

| Class | Role |
|---|---|
| `JagaAutoConfiguration` | wires everything when an `EntityManagerFactory` exists |
| `ExposedEntities` | scans `@AgentExposed` repositories, builds `ExposedEntity` (fields, policy, version field) |
| `EntityAccess` | reads entities as maps of plain values, associations as ids |
| `ChangeCapture` | `PostInsert`, `PostUpdate`, `PostDelete` listeners; records only inside a capture scope |
| `ChangeApplier` | applies a `Change` (or its inverse) to managed entities, checks expected values |
| `AgentActions` | action registry; canonical arguments for retries and hashing |
| `RetryGuard` | `putIfAbsent` reservation keyed by hashes; window and request-id retention |
| `CriticalFields` | which entity fields carry `@Critical` |
| `AccessAudit` | which fields carry `@AccessLogged`; writes entries when rows or diffs go to the agent |
| `Jaga` | the façade: propose, approve, reject, revert, rollback, verify |
| `AgentTools` | turns all of the above into Spring AI `ToolCallback`s |
| `JagaController` | review REST API |

## Flow of an action call

1. `AgentTools` reads agent and session from the tool context and parses the arguments.
2. `AgentActions` builds the canonical argument JSON; `RetryGuard` reserves the request or returns the
   earlier changeset.
3. `Jaga.dryRun` opens a new transaction, turns capture on, invokes the method through the Spring proxy,
   flushes, and rolls back. The captured changes form the changeset.
4. Approval mode and `@Critical` decide: commit now (run the method again for real, store as `APPLIED`)
   or store as `PENDING`.
5. `AccessAudit` logs `@AccessLogged` fields in the diff that goes back to the agent.
6. On approval, the method runs again in a committing transaction. Its own checks decide whether it
   still may; if not, `CONFLICT`.

## Design decisions

- **Re-execute actions instead of replaying rows.** Replaying recorded rows after a delay would write
  stale balances. Running the method again applies its locking and validation to current data.
- **Approval outside MCP.** An agent that can approve its own changes is not governed.
- **Undo as a new changeset.** History stays append-only and the hash chain stays valid.
- **Log reads where data leaves, not where it's loaded.** A `PostLoad` listener would log every internal
  read. Logging in `AgentTools` records exactly what reached the agent.
- **Hashes in the retry index.** Fixed size per entry, and no IBANs or names kept around.
- **Core without Spring.** The model, hashing and policies can be reused with another framework.
