# AGENTS.md

Instructions for coding agents. Part 1 is for working on this repository, part 2 for adding JAGA to
an application.

## 1. Working on JAGA

### Build and test

```bash
./gradlew build                          # compile + all tests
./gradlew :jaga-spring-boot-starter:test # starter integration tests (H2)
./gradlew :jaga-bench-banking:bootRun    # banking benchmark (embedded Postgres, ~1 min)
./gradlew :jaga-core:jmh                 # core micro-benchmark
```

Java 21, Gradle wrapper, Kotlin DSL. All tests must pass before you finish.

### Layout

- `jaga-core` (`io.github.alebabo.jaga.core`): model, annotations, hashing, policies. **No Spring or
  Hibernate dependency.** Keep it that way.
- `jaga-spring-boot-starter` (`io.github.alebabo.jaga.spring`): everything Spring/Hibernate/Spring AI.
- `jaga-demo-procurement`, `jaga-bench-banking`: apps using the starter.
- `docs/`: user documentation. Update it, `README.md` and `llms.txt` when behaviour or API changes.

See [docs/architecture.md](docs/architecture.md) for the components.

### Rules

- **Never expose approve, reject, revert or rollback as an MCP tool.** Agents must not approve their own
  writes. These stay REST-only (`JagaController`).
- **Never write field values to the access log**, and never keep argument values in the retry index
  (hashes only).
- Writes captured for a changeset must stay complete: if you add a write path, make sure
  `ChangeCapture` sees it, or refuse it.
- Changes to what `ChangesetHasher` hashes break existing chains. Treat it as a breaking change.
- Jackson 3: packages are `tools.jackson.*`, not `com.fasterxml.jackson.*` (annotations excepted).
- Compiler runs with `-parameters`; action tool schemas depend on it.
- Every behaviour change needs a test. Write the failing test first for bug fixes.

### Style

- Match the surrounding code: records, small classes, short Javadoc where intent isn't obvious, no
  comments that restate the code.
- Errors meant for the agent are `PolicyViolationException` with a message that tells the agent what to
  do next.
- Commit messages: conventional commits (`feat:`, `fix:`, `docs:`, `chore:`).

## 2. Adding JAGA to an application

When an application gives an AI agent access to a JPA database, use JAGA as follows:

1. Add `io.github.alebabo:jaga-spring-boot-starter` and
   `org.springframework.ai:spring-ai-starter-mcp-server-webmvc`.
2. **Writes with business rules go through `@AgentAction`** on the existing service method, not through
   `@AgentExposed(writes = true)`. Give money-moving actions an `undo` method with the same parameters.
3. Annotate entity fields:
   - money, payout destinations, permissions, prices → `@Critical("why")`
   - personal data (IBAN, email, phone, tax id, address) → `@AccessLogged("PII")`, and usually
     `masked` on the repository
   - secrets and internal notes → `hidden`
4. Keep the default `approval = IF_CRITICAL` unless there is a reason. Use `ALWAYS` for irreversible
   actions without an undo.
5. Protect `/jaga/**` with Spring Security (reviewer role). Never add a tool or endpoint that lets the
   agent approve.
6. Set the agent identity per call (`AgentTools.AGENT_CONTEXT_KEY`, `AgentTools.SESSION_CONTEXT_KEY` in
   the `ToolContext`) when several agents or users share one app.
7. Write a `description` on every `@AgentExposed` and `@AgentAction`, addressed to the agent.

Details: [docs/getting-started.md](docs/getting-started.md), [docs/reference.md](docs/reference.md).
