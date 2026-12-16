# JAGA — Java Agent Governance API

[![Maven Central](https://img.shields.io/maven-central/v/io.github.alebabo/jaga-spring-boot-starter)](https://central.sonatype.com/artifact/io.github.alebabo/jaga-spring-boot-starter)
[![License](https://img.shields.io/badge/license-Apache%202.0-blue)](LICENSE)
![Java 21](https://img.shields.io/badge/Java-21-orange) ![Spring Boot 4.2](https://img.shields.io/badge/Spring%20Boot-4.2-green)

**Let AI agents touch your production data, safely.**

*Jaga* means "to guard" in Malay and Indonesian: agents propose, humans hold the veto.

**JAGA (Java Agent Governance API) is an open-source Spring Boot starter that gives AI agents governed
write access to a JPA database over MCP: every agent write becomes a reviewable changeset that a human
approves, rejects or undoes.**

JAGA turns Spring Data repositories and service methods into [MCP](https://modelcontextprotocol.io)
tools for AI agents. Reads are masked and bounded. Writes run as a dry run, show up as a diff, and wait
for a human. Everything is logged, undoable, and chained in a tamper-evident audit trail.

```java
@AgentAction(description = "Transfers money between two accounts", undo = "reverseTransfer")
public void transfer(long fromAccount, long toAccount, BigDecimal amount) { ... }

@Critical("money")                                  BigDecimal balance;
@Critical("payout destination") @AccessLogged("PII") String iban;
```

Your agent (Claude, Cursor, any MCP client) gets a `transfer` tool. It can call it, but the transfer
only happens after a human approves the diff, a retried call never pays twice, and every read of an IBAN
is logged with the agent that read it.

## Why

Agents with database access fail in known ways: they write wrong data, retry payments, leak PII into
their context, read whole tables, and nobody can say afterwards what changed and why. Most MCP database
servers answer this with "read-only". JAGA lets agents **propose** writes instead:

```
agent ── tool call ──▶ dry run in a throwaway transaction, every flushed row recorded, rolled back
                                       │
                                       ▼
                          changeset (PENDING) + diff
                                       │
                       human: approve / reject  (HTTP, never an agent tool)
                                       │
                                       ▼
                 run again on current data ──▶ APPLIED   or   CONFLICT
                                       │
                        undo one, or roll back a whole agent
```

## Features

- **Staged writes.** Row tools and `@AgentAction` methods run as a dry run; a human approves the diff.
- **Your rules apply.** Actions run your service code with its validation, on the dry run and again on
  approval. No stale reads, no half-applied transfers.
- **Conflict-safe.** Approval never overwrites data that changed in between; it ends in `CONFLICT`.
- **Undo.** Per changeset (compensating method or inverse rows), or everything one agent did.
- **`@Critical` fields.** Changes need approval and go to a critical change log.
- **`@AccessLogged` fields.** Every read handed to an agent is logged: which agent, session, tool, why.
- **Retries run once.** Repeated action calls are recognised, with or without an idempotency key.
- **Field policies.** `masked`, `hidden`, `readOnly`; bounded, paginated lists.
- **Audit hash chain.** SHA-256 over all changesets; `GET /jaga/verify` finds tampering.

## Install

```kotlin
implementation("io.github.alebabo:jaga-spring-boot-starter:0.1.0")
implementation("org.springframework.ai:spring-ai-starter-mcp-server-webmvc")
```

```xml
<dependency>
  <groupId>io.github.alebabo</groupId>
  <artifactId>jaga-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

Requires Java 21, Spring Boot 4.2, Spring AI 2.1.

## Quick start

Run the demo:

```bash
./gradlew :jaga-demo-procurement:bootRun
claude mcp add --transport http jaga http://localhost:8080/mcp
```

Ask: *"Find parts where one supplier is much more expensive than another and propose a price update for
the expensive one."* The changeset appears in the review UI at `http://localhost:8080/jaga/index.html`.

To use JAGA in your own app, see [Getting started](docs/getting-started.md).

## Benchmark

8 simulated agents against Postgres 18, one of them making typical LLM mistakes 30% of the time
([details](docs/benchmark.md)):

| | Raw SQL tool | Guarded service | Same service via JAGA |
|---|---|---|---|
| Money drift | non-zero every run | 0 | 0 |
| IBANs changed to attacker's | 2 | 2 | **0** (rejected in review) |
| Retries (immediate and after approval) | executed twice | executed twice | **run once** |
| Wrong (existing) recipient | executed, no trace | executed | executed, **undone after audit** |
| Rolling back the chaos agent | – | – | 87 undone, 4 refused (data moved on), drift 0 |
| Agent op p50 | 2.5 ms | 3.0 ms | 4.8 ms |

Good code already protects invariants. What it cannot judge is intent, which is where review, the logs
and undo come in.

## How JAGA compares

| | Read-only MCP DB server | Raw SQL / write tool | Spring AI `@Tool` | **JAGA** |
|---|---|---|---|---|
| Agent can change data | no | yes, immediately | yes, immediately | yes, after human approval |
| Runs your business rules | – | no | yes | yes, on dry run and on approval |
| Diff before write | – | no | no | yes |
| Retries deduplicated | – | no | no | yes |
| Undo / rollback per agent | – | no | no | yes |
| PII read log | no | no | no | yes (`@AccessLogged`) |
| Tamper-evident audit | no | no | no | yes (SHA-256 chain) |

## FAQ

**How do I let an AI agent write to my production database safely?**
Expose the write as an `@AgentAction` on your existing service method. The agent's call runs as a dry run
in a rolled-back transaction, a human approves the diff at `/jaga`, and only then does the method run for
real. Mark money and payout fields with `@Critical`.

**Does JAGA work with Claude, Cursor or ChatGPT?**
Yes, with any MCP client. JAGA publishes its tools through the Spring AI MCP server
(`/mcp`, streamable HTTP).

**Can the agent approve its own changes?**
No. Approve, reject, undo and rollback are REST endpoints only, never MCP tools. Protect `/jaga/**` with
Spring Security.

**What happens if the data changed between proposal and approval?**
The changeset is re-executed on current data. If the rows it touched changed in between, it ends in
`CONFLICT` and nothing is overwritten.

**What if an agent retries a payment?**
Repeated calls with the same canonical arguments (or the same `requestId`) are recognised and run once.

**Do I need to rewrite my app?**
No. You annotate existing Spring Data repositories, service methods and entity fields. Nothing else
changes.

**Is it production ready?**
It is a 0.x release. See [Current limits](#current-limits): changesets are in memory by default.

## Documentation

| | |
|---|---|
| [Getting started](docs/getting-started.md) | add JAGA to a Spring Boot app, step by step |
| [Concepts](docs/concepts.md) | changesets, dry run, approval, conflicts, retries, logs, rollback |
| [Reference](docs/reference.md) | annotations, properties, MCP tools, REST API, log formats |
| [Security model](docs/security.md) | what JAGA protects against, and what not |
| [Architecture](docs/architecture.md) | modules, components, design decisions |
| [Benchmark](docs/benchmark.md) | setup and full results |
| [llms.txt](llms.txt) | index for AI assistants |
| [AGENTS.md](AGENTS.md) | for coding agents working on or with JAGA |

## Modules

- `jaga-core`: changeset model, field policy, hash chain, annotations. No Spring dependency.
- `jaga-spring-boot-starter`: Hibernate change capture, replay, MCP tools, review API and UI.
- `jaga-demo-procurement`: suppliers, parts and purchase prices.
- `jaga-bench-banking`: the banking benchmark.

## Current limits

- Changesets are kept in memory and lost on restart. A JDBC store is next.
- Native SQL, bulk JPQL updates and database triggers bypass capture.
- Single-column ids only. Collections are not exposed.
- Inserts with generated ids get a new id on approval; undoing a delete re-creates the row with a new id.
- Through the MCP server, all clients share one agent name unless you set it per call.

## Roadmap

- [x] `@AgentAction` with dry run, re-execution on approval, compensating undo
- [x] `@Critical` fields and critical change log
- [x] Retry detection with canonical arguments and optional `requestId`
- [x] `@AccessLogged` read log, rollback by agent, activity view
- [ ] JDBC changeset store + Flyway migration
- [ ] Agent identity from MCP sessions and authentication
- [x] Maven Central release
- [ ] Spring AI tool-call confirmation integration
- [ ] Batch proposals (one changeset, many rows)
- [ ] Postgres Testcontainers suite

## License

Apache 2.0

---

Keywords: AI agent governance, MCP server for Spring Boot, human-in-the-loop database writes, agent
guardrails for Java, Spring AI MCP, approval workflow for LLM tool calls, audit trail for AI agents,
JPA, Hibernate, Model Context Protocol, agentic AI safety, changeset approval, undo for AI agents, Claude and
Cursor tools for Java, Maven Central `io.github.alebabo:jaga-spring-boot-starter`.
