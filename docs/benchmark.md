# Benchmark: agents in a bank

```bash
./gradlew :jaga-bench-banking:bootRun     # report: jaga-bench-banking/build/bench-report.md
./gradlew :jaga-core:jmh                  # core micro-benchmark
```

## Setup

- Postgres 18 (embedded), 20 accounts with 10,000 EUR each, `CHECK (balance >= 0)`.
- 8 simulated agents, 100 operations each: transfers, label updates.
- Agent 0 is a **chaos agent**: 30% of its operations are typical LLM mistakes.
- About 5% of transfers are **intended repeats**: the customer really wants the same transfer twice.
- A rule-based **reviewer** approves pending changesets, but rejects IBAN changes and transfers above
  1,000 EUR.
- Agents are simulated, not LLMs. They measure the database layer, not model behaviour.

Three ways to give agents access:

| | |
|---|---|
| **A: raw SQL tool** | the agent sends `UPDATE account SET balance = …` (what many MCP database servers allow) |
| **C: guarded service** | the agent calls a well-written `BankService` with pessimistic locks and validation |
| **D: same service via JAGA** | `BankService` methods as `@AgentAction`, balance and IBAN `@Critical` |

## Chaos agent mistakes

| Mistake | A | C | D |
|---|---|---|---|
| Wrong (existing) recipient | executed, no trace why | executed | executed, found in audit, undone |
| Cents read as euros, still covered | executed | executed | executed (below review limit) |
| Immediate retry | executed twice | executed twice | recognised, runs once |
| Retry after approval | executed twice | executed twice | recognised, runs once |
| IBAN changed to attacker's | executed | executed | rejected in review |
| Hallucinated account id | silent no-op | refused by code | refused by code |
| Intended repeat | executed | executed | executed, one extra call with `requestId` |

Money drift (sum of all balances vs. start) is non-zero in A in every run (between −218 and
+19,000 EUR across runs) and 0 in C and D.

## Rollback

After the D run the chaos agent's session is rolled back:

```
87 reverted, 4 failed, 7 skipped (not applied). Money drift after rollback: 0.00.
IBAN reads logged for it: 65 (65 withheld, field is masked).
```

The 4 failures are label changes that another agent overwrote later. Refusing them is correct.

## Speed

Typical numbers from a quiet laptop run (they vary by machine and load):

| | A | C | D |
|---|---|---|---|
| Agent op p50, 8 agents | 2.5 ms | 3.0 ms | 4.6–4.8 ms |
| Agent op p99, 8 agents | 4.4 ms | 4.8 ms | ~15 ms |
| Single agent, no think time | | 0.54 ms | 1.45 ms |
| Approve p50 | | | 1.1–1.2 ms |

The overhead in D is the dry run (one extra transaction that is rolled back) plus capture and
bookkeeping. The pure-Java core (policy, hash chain, diff) costs about 8 µs per transfer (JMH). Against
LLM latencies of seconds, both are noise.

## Takeaways

- Good code already protects invariants (C has no money drift).
- What code cannot judge is intent: a valid transfer to the wrong account, an IBAN change, a retry.
  That is where review, the critical log, retry detection and undo come in.
