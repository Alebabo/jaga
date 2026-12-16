# Changelog

All notable changes. Format based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## [Unreleased]

## [0.1.0] - 2026-12-16

First release on Maven Central as `io.github.alebabo:jaga-core` and
`io.github.alebabo:jaga-spring-boot-starter`.

### Added

- `@AgentExposed` repositories as MCP tools: masked, hidden and read-only fields, bounded lists,
  staged row writes with diff and human approval.
- `@AgentAction` service methods as tools: dry run, re-execution on approval, compensating `undo`,
  approval modes `ALWAYS`, `IF_CRITICAL`, `NEVER`.
- `@Critical` fields with JSON-lines critical change log.
- Retry detection for actions, per agent, with optional `requestId`; canonical argument comparison;
  hash-only index.
- `@AccessLogged` fields: log of reads handed to agents, values never logged.
- Rollback of all changes of one agent (`POST /jaga/rollback`) and activity view (`GET /jaga/activity`).
- SHA-256 hash chain over changesets, `GET /jaga/verify`.
- Review REST API and UI.
- Procurement demo, banking benchmark, JMH core benchmark.
- Documentation: `docs/`, `llms.txt`, `AGENTS.md`.

### Changed

- Renamed from Vetum to JAGA (Java Agent Governance API): packages `io.github.alebabo.jaga.*`, modules
  `jaga-*`, properties `jaga.*`, REST path `/jaga`.
