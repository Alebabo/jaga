# Security policy

JAGA sits between AI agents and production data, so security reports are taken seriously.

## Reporting a vulnerability

Please do **not** open a public issue. Report privately via
[GitHub security advisories](https://github.com/Alebabo/jaga/security/advisories/new).

Include what an attacker (or a misbehaving agent) can do, the affected version, and steps to reproduce.
You will get an answer within a week.

Examples of what counts:

- an agent can apply, approve or revert a change without a human,
- a write bypasses change capture and does not appear in the changeset,
- a masked or hidden value reaches the agent or the access log,
- the hash chain accepts a modified changeset.

## Supported versions

Only the latest version on `main` is supported while JAGA is below 1.0.

See [docs/security.md](docs/security.md) for the security model and its known limits.
