package io.github.alebabo.vetum.bench;

import io.github.alebabo.vetum.bench.BankingBenchmark.Chaos;
import io.github.alebabo.vetum.bench.BankingBenchmark.Result;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.LongAdder;
import java.util.stream.Collectors;

final class Report {

    private Report() {
    }

    static String render(List<Result> results, List<String> criticalLog, int brokenLink) {
        StringBuilder out = new StringBuilder("# Banking benchmark\n\n");
        out.append(("%d accounts x %s EUR, %d agents x %d ops, think time %d ms, chaos agent error rate %.0f%%, "
                + "%.0f%% label updates. Postgres 18 (embedded), JDBC pool 20, CHECK (balance >= 0).%n%n")
                .formatted(BankingBenchmark.ACCOUNTS, BankingBenchmark.INITIAL_BALANCE, BankingBenchmark.AGENTS,
                        BankingBenchmark.OPS_PER_AGENT, BankingBenchmark.THINK_MS, BankingBenchmark.CHAOS_RATE * 100,
                        BankingBenchmark.LABEL_RATE * 100));

        out.append("## Correctness\n\n| Scenario | Money drift | Negative balances | IBANs hijacked | Refused by code | Unexpected errors |\n|---|---|---|---|---|---|\n");
        for (Result r : results) {
            BigDecimal drift = r.totalAfter.subtract(r.totalBefore);
            out.append("| %s | %s | %d | %d | %d | %s |%n".formatted(r.name, drift.signum() == 0 ? "0" : drift.toPlainString(),
                    r.negativeAccounts, r.ibanChanged, r.refusedByCode.sum(), r.agentErrors.isEmpty() ? "-" : r.agentErrors));
        }

        out.append("\n## Chaos agent mistakes\n\n| Mistake | ");
        List<Result> chaotic = results.stream().filter(r -> !r.chaosAttempts.isEmpty()).toList();
        chaotic.forEach(r -> out.append(r.name).append(" | "));
        out.append("\n|---|").append("---|".repeat(chaotic.size())).append('\n');
        for (Chaos mistake : Chaos.values()) {
            out.append("| ").append(mistake).append(" | ");
            for (Result r : chaotic) {
                LongAdder attempts = r.chaosAttempts.get(mistake);
                out.append(attempts == null ? "-" : attempts.sum() + " tries: " + outcomes(r.chaosOutcomes.get(mistake)))
                        .append(" | ");
            }
            out.append('\n');
        }

        out.append("\n## Intended repeats (customer really wants the same transfer twice)\n\n"
                + "| Scenario | Intended | Second one executed | Extra calls needed |\n|---|---|---|---|\n");
        for (Result r : chaotic) {
            out.append("| %s | %d | %d | %d |%n".formatted(r.name, r.intendedRepeats.sum(),
                    r.intendedRepeatsExecuted.sum(), r.extraCallsForIntendedRepeats.sum()));
        }

        out.append("\n## Speed\n\n| Scenario | Ops | Wall time | Agent ops/s | Agent op p50 | p95 | p99 | Approve p50 | Approve p99 |\n|---|---|---|---|---|---|---|---|---|\n");
        for (Result r : results) {
            long[] agent = sorted(r.agentLatency);
            long[] approve = sorted(r.approveLatency);
            out.append("| %s | %d | %s | %.0f | %s | %s | %s | %s | %s |%n".formatted(r.name, r.operations.sum(),
                    ms(r.wallNanos), r.operations.sum() / (r.agentPhaseNanos / 1e9),
                    ms(pct(agent, 50)), ms(pct(agent, 95)), ms(pct(agent, 99)),
                    approve.length == 0 ? "-" : ms(pct(approve, 50)), approve.length == 0 ? "-" : ms(pct(approve, 99))));
        }

        out.append("\n## Vetum details\n\n");
        for (Result r : results) {
            if (!r.statusCounts.isEmpty()) {
                out.append("- ").append(r.name).append(": changesets ").append(r.statusCounts)
                        .append(", reviewer races ").append(r.reviewerRaces.sum()).append('\n');
            }
        }
        for (Result r : results) {
            if (r.rollback == null) {
                continue;
            }
            Map<String, Long> reasons = r.rollback.failed().values().stream().collect(Collectors.groupingBy(
                    reason -> String.valueOf(reason).replaceAll("\\d+(\\.\\d+)?", "N"), TreeMap::new,
                    Collectors.counting()));
            out.append("Rollback of the chaos agent (").append(r.name).append("): ")
                    .append(r.rollback.reverted().size()).append(" reverted, ")
                    .append(r.rollback.failed().size()).append(" failed ").append(reasons).append(", ")
                    .append(r.rollback.skipped().size()).append(" skipped (not applied). Money drift after rollback: ")
                    .append(r.totalAfterRollback.subtract(r.totalBefore).toPlainString())
                    .append(". IBAN reads logged for it: ").append(r.ibanReads[0])
                    .append(" (").append(r.ibanReads[1]).append(" withheld, field is masked).\n");
        }
        out.append("\nCritical change log (scenario D): ").append(criticalLog.size()).append(" entries");
        criticalLog.stream().map(l -> l.replaceAll("\"at\":\"[^\"]+\",", "").replaceAll("\"changesetHash\":\"[^\"]+\",", ""))
                .filter(l -> l.contains("HACKED") || l.contains("chaos:WRONG")).limit(3)
                .forEach(l -> out.append("\n\n    ").append(l));
        out.append("\n\nAudit hash chain: ").append(brokenLink < 0 ? "intact" : "broken at " + brokenLink).append('\n');
        return out.toString();
    }

    private static String outcomes(Map<String, LongAdder> outcomes) {
        if (outcomes == null) {
            return "-";
        }
        StringBuilder text = new StringBuilder();
        outcomes.forEach((outcome, count) -> text.append(text.isEmpty() ? "" : "; ").append(count.sum()).append("x ").append(outcome));
        return text.toString();
    }

    private static long[] sorted(Collection<Long> values) {
        return values.stream().mapToLong(Long::longValue).sorted().toArray();
    }

    private static long pct(long[] sorted, int percentile) {
        if (sorted.length == 0) {
            return 0;
        }
        return sorted[Math.min(sorted.length - 1, (int) Math.ceil(percentile / 100.0 * sorted.length) - 1)];
    }

    private static String ms(long nanos) {
        return nanos >= 1_000_000_000L ? "%.2f s".formatted(nanos / 1e9) : "%.2f ms".formatted(nanos / 1e6);
    }
}
