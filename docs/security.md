# Security model

## What JAGA protects against

| Risk | How |
|---|---|
| Agent writes wrong or harmful data | no direct writes; dry run, diff, human approval |
| Agent approves its own writes | approval, revert and rollback are HTTP-only, never MCP tools |
| Approved change overwrites newer data | conflict check on approval and undo |
| Agent breaks business rules | actions run your service code, on dry run and again on approval |
| Retry runs a payment twice | retry guard per agent, optional `requestId` |
| Agent leaks PII into its context | `masked` and `hidden` fields; masked fields can't be filtered on, so values can't be guessed |
| Agent reads whole tables | `maxResults` cap and pagination |
| "Which agent saw this customer's IBAN?" | access log for `@AccessLogged` fields |
| Undoing a bad agent session | rollback by agent |
| Silent edits to the audit trail | SHA-256 hash chain, `GET /jaga/verify` |

## What it does not protect against

- **An unprotected review API.** Anyone who can reach `/jaga/**` can approve. Put it behind Spring
  Security with a reviewer role. Set `jaga.api.enabled=false` if you build your own review flow.
- **Reviewers who click approve without reading.** Keep `@Critical` for what really matters, so the
  review queue stays short.
- **Prompt injection that steers an agent within its permissions.** JAGA limits what an injected agent
  can do and shows what it tried; it does not detect the injection.
- **Writes outside JPA.** Native SQL, bulk JPQL updates and database triggers are not captured. An
  action that uses them shows an empty or partial diff.
- **Reads outside JAGA's tools.** Your own queries, projections and data an action reads without
  returning it are not in the access log.
- **Someone with write access to the changeset store.** The hash chain detects edits to single
  changesets, but whoever can rewrite all of them can recompute the chain. Anchor the latest hash
  somewhere else if this matters.
- **Agent identity spoofing.** The agent name comes from the tool context. If several clients share one
  MCP server, they share one name. See [agent identity](concepts.md#agent-identity).

## Data in logs

- The **critical change log** contains before and after values of critical fields, including masked
  ones. Treat it like the database.
- The **access log** contains entity, id and field names, never values.
- The **retry index** contains only SHA-256 hashes.

## Reporting a vulnerability

See [SECURITY.md](../SECURITY.md).
