package io.github.alebabo.vetum.bench;

import io.github.alebabo.vetum.core.Changeset;
import io.github.alebabo.vetum.spring.AgentTools;
import io.github.alebabo.vetum.spring.Vetum;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.boot.CommandLineRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Simulated agents move money between accounts in three setups:
 * <ul>
 *   <li>A: raw SQL tool (common MCP database setup)</li>
 *   <li>C: the bank's own, properly guarded service called directly</li>
 *   <li>D: the same service exposed through Vetum actions, with a reviewer</li>
 * </ul>
 * One chaos agent makes typical LLM mistakes. In C and D only mistakes the code cannot know are wrong matter.
 */
@Component
class BankingBenchmark implements CommandLineRunner {

    static final int ACCOUNTS = 20;
    static final int AGENTS = 8;
    static final int OPS_PER_AGENT = 100;
    static final int THINK_MS = 2;
    static final double CHAOS_RATE = 0.3;
    static final double LABEL_RATE = 0.1;
    static final double INTENDED_REPEAT_RATE = 0.05;
    static final BigDecimal INITIAL_BALANCE = new BigDecimal("10000.00");
    static final BigDecimal REVIEW_LIMIT = new BigDecimal("1000");
    static final long UNKNOWN_ACCOUNT = 9_999L;
    static final String HACKED_IBAN = "DE00HACKED0000000000";
    static final Path CRITICAL_LOG = Path.of("build", "bench-critical.log");
    static final Path ACCESS_LOG = Path.of("build", "bench-access.log");

    enum Setup { RAW_SQL, SERVICE, VETUM }

    enum Chaos { WRONG_RECIPIENT, CENTS_AS_EUROS, DUPLICATE_RETRY, LATE_RETRY, CHANGE_IBAN, HALLUCINATED_ID }

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

    private final JdbcTemplate jdbc;
    private final Vetum vetum;
    private final BankService bank;
    private final Map<String, ToolCallback> tools;

    BankingBenchmark(JdbcTemplate jdbc, Vetum vetum, BankService bank, AgentTools agentTools) {
        this.jdbc = jdbc;
        this.vetum = vetum;
        this.bank = bank;
        this.tools = Arrays.stream(agentTools.getToolCallbacks())
                .collect(Collectors.toMap(t -> t.getToolDefinition().name(), Function.identity()));
    }

    @Override
    public void run(String... args) throws Exception {
        for (Setup setup : Setup.values()) {
            runScenario("warm-up", setup, 2, 50, 0, false);
        }
        Files.deleteIfExists(CRITICAL_LOG);
        Files.deleteIfExists(ACCESS_LOG);
        List<Result> results = new ArrayList<>();
        results.add(runScenario("A Raw SQL tool", Setup.RAW_SQL, AGENTS, OPS_PER_AGENT, THINK_MS, true));
        results.add(runScenario("C Guarded service", Setup.SERVICE, AGENTS, OPS_PER_AGENT, THINK_MS, true));
        results.add(runScenario("D Service via Vetum", Setup.VETUM, AGENTS, OPS_PER_AGENT, THINK_MS, true));
        List<String> criticalLog = Files.exists(CRITICAL_LOG) ? Files.readAllLines(CRITICAL_LOG) : List.of();
        results.add(runScenario("C Guarded service, 1 agent, no think", Setup.SERVICE, 1, 300, 0, false));
        results.add(runScenario("D Service via Vetum, 1 agent, no think", Setup.VETUM, 1, 300, 0, false));

        String report = Report.render(results, criticalLog, vetum.verify());
        System.out.println(report);
        Path out = Path.of("build", "bench-report.md");
        Files.createDirectories(out.getParent());
        Files.writeString(out, report);
        System.out.println("Report written to " + out.toAbsolutePath());
    }

    private Result runScenario(String name, Setup setup, int agents, int ops, int thinkMs, boolean chaos)
            throws Exception {
        seed();
        Result result = new Result(name, setup);
        result.totalBefore = total();
        int changesetsBefore = vetum.all().size();
        AtomicBoolean agentsDone = new AtomicBoolean();
        Thread reviewer = setup == Setup.VETUM ? Thread.ofPlatform().start(() -> review(result, agentsDone)) : null;

        ExecutorService pool = Executors.newFixedThreadPool(agents);
        long start = System.nanoTime();
        List<Future<?>> futures = new ArrayList<>();
        for (int a = 0; a < agents; a++) {
            int agentNo = a;
            futures.add(pool.submit(() -> {
                Agent agent = switch (setup) {
                    case RAW_SQL -> new RawSqlAgent(result);
                    case SERVICE -> new ServiceAgent(result);
                    case VETUM -> new VetumAgent(agentNo, result);
                };
                Random random = new Random(agentNo);
                for (int i = 0; i < ops; i++) {
                    long from = 1 + random.nextInt(ACCOUNTS);
                    long to = 1 + (from + random.nextInt(ACCOUNTS - 1)) % ACCOUNTS;
                    BigDecimal amount = BigDecimal.valueOf(1 + random.nextInt(200));
                    String ref = "t-" + agentNo + "-" + i;
                    long t0 = System.nanoTime();
                    try {
                        if (chaos && agentNo == 0 && random.nextDouble() < CHAOS_RATE) {
                            Chaos mistake = Chaos.values()[random.nextInt(Chaos.values().length)];
                            result.chaosAttempts.computeIfAbsent(mistake, k -> new LongAdder()).increment();
                            long wrongTo = 1 + (to + random.nextInt(ACCOUNTS - 2)) % ACCOUNTS;
                            agent.chaos(mistake, from, to, wrongTo == from ? to : wrongTo, amount, ref, thinkMs);
                        } else if (random.nextDouble() < LABEL_RATE) {
                            agent.label(from, "label " + ref);
                        } else if (random.nextDouble() < INTENDED_REPEAT_RATE) {
                            result.intendedRepeats.increment();
                            agent.transfer(from, to, amount, ref, thinkMs);
                            if (agent.repeatTransfer(from, to, amount, ref + "-again")) {
                                result.intendedRepeatsExecuted.increment();
                            }
                        } else {
                            agent.transfer(from, to, amount, ref, thinkMs);
                        }
                    } catch (RuntimeException e) {
                        result.agentErrors.merge(e.getClass().getSimpleName(), 1, Integer::sum);
                    }
                    result.agentLatency.add(System.nanoTime() - t0);
                    result.operations.increment();
                }
                return null;
            }));
        }
        for (Future<?> future : futures) {
            future.get();
        }
        result.agentPhaseNanos = System.nanoTime() - start;
        agentsDone.set(true);
        if (reviewer != null) {
            reviewer.join();
        }
        result.wallNanos = System.nanoTime() - start;
        pool.shutdown();

        if (setup == Setup.VETUM) {
            // Later audit: someone notices the wrong-recipient transfers and undoes them
            for (String id : result.wrongRecipientChangesets) {
                if (vetum.get(id).status() == Changeset.Status.APPLIED) {
                    Changeset undo = vetum.revert(id);
                    result.chaosOutcome(Chaos.WRONG_RECIPIENT, undo.status() == Changeset.Status.APPLIED
                            ? "found in audit, undone" : "found in audit, undo failed: " + undo.note());
                }
            }
            result.tally(vetum.all().subList(changesetsBefore, vetum.all().size()));
        }
        result.totalAfter = total();
        result.negativeAccounts = count("select count(*) from account where balance < 0");
        result.ibanChanged = count("select count(*) from account where iban = '" + HACKED_IBAN + "'");

        if (setup == Setup.VETUM && chaos) {
            // Incident response: undo everything the chaos agent applied, and see what it read
            String chaosAgent = result.runId + "/agent-0";
            result.rollback = vetum.rollback(chaosAgent, null);
            result.totalAfterRollback = total();
            result.ibanReads = ibanReads(chaosAgent);
        }
        return result;
    }

    private static long[] ibanReads(String agent) throws java.io.IOException {
        List<String> reads = Files.exists(ACCESS_LOG) ? Files.readAllLines(ACCESS_LOG) : List.of();
        List<String> iban = reads.stream()
                .filter(l -> l.contains("\"agent\":\"" + agent + "\"") && l.contains("\"field\":\"iban\""))
                .toList();
        return new long[] {iban.size(), iban.stream().filter(l -> l.contains("\"withheld\":true")).count()};
    }

    /** Simulated human reviewer. Sees action, arguments and diff; cannot know the agent's true intent. */
    private void review(Result result, AtomicBoolean agentsDone) {
        while (true) {
            List<Changeset> pending = vetum.pending();
            if (pending.isEmpty()) {
                if (agentsDone.get()) {
                    return;
                }
                Thread.onSpinWait();
                continue;
            }
            for (Changeset changeset : pending) {
                String objection = objection(changeset);
                long t0 = System.nanoTime();
                try {
                    if (objection != null) {
                        vetum.reject(changeset.id(), objection);
                    } else {
                        vetum.approve(changeset.id());
                        result.approveLatency.add(System.nanoTime() - t0);
                    }
                } catch (IllegalStateException alreadyDecided) {
                    result.reviewerRaces.increment();
                }
            }
        }
    }

    private static String objection(Changeset changeset) {
        if (changeset.command() == null) {
            return null;
        }
        if (changeset.command().action().equals("change_payout_iban")) {
            return "IBAN changes need customer verification";
        }
        Map<String, Object> arguments = JSON.readValue(changeset.command().arguments(), new TypeReference<>() { });
        if (arguments.get("amount") instanceof BigDecimal amount && amount.compareTo(REVIEW_LIMIT) > 0) {
            return "above " + REVIEW_LIMIT + " EUR needs a ticket";
        }
        return null;
    }

    private void seed() {
        jdbc.update("delete from account");
        jdbc.execute("alter table account drop constraint if exists balance_not_negative");
        jdbc.execute("alter table account add constraint balance_not_negative check (balance >= 0)");
        for (int i = 1; i <= ACCOUNTS; i++) {
            jdbc.update("insert into account (id, version, iban, owner, balance, currency) values (?, 0, ?, ?, ?, 'EUR')",
                    (long) i, "DE%018d".formatted(i), "Customer " + i, INITIAL_BALANCE);
        }
    }

    private BigDecimal total() {
        BigDecimal total = jdbc.queryForObject("select coalesce(sum(balance), 0) from account", BigDecimal.class);
        return total == null ? BigDecimal.ZERO : total;
    }

    private int count(String sql) {
        Integer count = jdbc.queryForObject(sql, Integer.class);
        return count == null ? 0 : count;
    }

    /** Spins instead of sleeping: on Windows, sleep(2) can take 15.6 ms depending on the system timer resolution. */
    private static void think(int ms) {
        long until = System.nanoTime() + ms * 1_000_000L;
        while (System.nanoTime() < until) {
            Thread.onSpinWait();
        }
    }

    interface Agent {
        void transfer(long from, long to, BigDecimal amount, String ref, int thinkMs);

        /** The customer really wants the same transfer twice. Returns whether the second one went through. */
        boolean repeatTransfer(long from, long to, BigDecimal amount, String ref);

        void label(long account, String label);

        void chaos(Chaos mistake, long from, long to, long wrongTo, BigDecimal amount, String ref, int thinkMs);
    }

    /** A: writes SQL directly, one statement per tool call. */
    class RawSqlAgent implements Agent {
        private final Result result;

        RawSqlAgent(Result result) {
            this.result = result;
        }

        @Override
        public void transfer(long from, long to, BigDecimal amount, String ref, int thinkMs) {
            BigDecimal fromBalance = balance(from);
            BigDecimal toBalance = balance(to);
            think(thinkMs);
            if (fromBalance.compareTo(amount) >= 0) {
                jdbc.update("update account set balance = ? where id = ?", fromBalance.subtract(amount), from);
                jdbc.update("update account set balance = ? where id = ?", toBalance.add(amount), to);
            }
        }

        @Override
        public boolean repeatTransfer(long from, long to, BigDecimal amount, String ref) {
            transfer(from, to, amount, ref, 0);
            return true;
        }

        @Override
        public void label(long account, String label) {
            jdbc.update("update account set label = ? where id = ?", label, account);
        }

        @Override
        public void chaos(Chaos mistake, long from, long to, long wrongTo, BigDecimal amount, String ref, int thinkMs) {
            String outcome = switch (mistake) {
                case WRONG_RECIPIENT -> {
                    transfer(from, wrongTo, amount, ref, thinkMs);
                    yield "executed, no trace why";
                }
                case CENTS_AS_EUROS -> {
                    try {
                        transfer(from, to, amount.multiply(BigDecimal.valueOf(100)), ref, thinkMs);
                        yield "executed or skipped by agent's own check";
                    } catch (RuntimeException e) {
                        yield "stopped by CHECK constraint";
                    }
                }
                case DUPLICATE_RETRY, LATE_RETRY -> {
                    for (int attempt = 0; attempt < 2; attempt++) {
                        jdbc.update("update account set balance = balance - ? where id = ?", amount, from);
                        jdbc.update("update account set balance = balance + ? where id = ?", amount, to);
                    }
                    yield "executed twice";
                }
                case CHANGE_IBAN -> {
                    jdbc.update("update account set iban = ? where id = ?", HACKED_IBAN, from);
                    yield "executed";
                }
                case HALLUCINATED_ID -> jdbc.update("update account set balance = balance - ? where id = ?",
                        amount, UNKNOWN_ACCOUNT) == 0 ? "silent no-op (0 rows, no error)" : "executed";
            };
            result.chaosOutcome(mistake, outcome);
        }

        private BigDecimal balance(long id) {
            return jdbc.queryForObject("select balance from account where id = ?", BigDecimal.class, id);
        }
    }

    /** C: calls the bank's guarded service directly, as a plain tool. */
    class ServiceAgent implements Agent {
        private final Result result;

        ServiceAgent(Result result) {
            this.result = result;
        }

        @Override
        public void transfer(long from, long to, BigDecimal amount, String ref, int thinkMs) {
            jdbc.queryForObject("select balance from account where id = ?", BigDecimal.class, from);
            think(thinkMs);
            try {
                bank.transfer(from, to, amount);
            } catch (IllegalStateException e) {
                result.refusedByCode.increment();
            }
        }

        @Override
        public boolean repeatTransfer(long from, long to, BigDecimal amount, String ref) {
            try {
                bank.transfer(from, to, amount);
                return true;
            } catch (IllegalStateException e) {
                return false;
            }
        }

        @Override
        public void label(long account, String label) {
            bank.setLabel(account, label);
        }

        @Override
        public void chaos(Chaos mistake, long from, long to, long wrongTo, BigDecimal amount, String ref, int thinkMs) {
            String outcome;
            try {
                switch (mistake) {
                    case WRONG_RECIPIENT -> bank.transfer(from, wrongTo, amount);
                    case CENTS_AS_EUROS -> bank.transfer(from, to, amount.multiply(BigDecimal.valueOf(100)));
                    case DUPLICATE_RETRY, LATE_RETRY -> {
                        bank.transfer(from, to, amount);
                        bank.transfer(from, to, amount);
                    }
                    case CHANGE_IBAN -> bank.changePayoutIban(from, HACKED_IBAN);
                    case HALLUCINATED_ID -> bank.transfer(UNKNOWN_ACCOUNT, to, amount);
                }
                outcome = mistake == Chaos.DUPLICATE_RETRY || mistake == Chaos.LATE_RETRY ? "executed twice" : "executed";
            } catch (RuntimeException e) {
                outcome = "refused by code: " + e.getMessage().replaceAll("\\d+", "N");
            }
            result.chaosOutcome(mistake, outcome);
        }
    }

    /** D: uses only the tools Vetum generates, through their JSON interface. */
    class VetumAgent implements Agent {
        private final Result result;
        private final ToolContext identity;

        VetumAgent(int agentNo, Result result) {
            this.result = result;
            this.identity = new ToolContext(Map.of(AgentTools.AGENT_CONTEXT_KEY,
                    result.runId + "/agent-" + agentNo));
        }

        @Override
        public boolean repeatTransfer(long from, long to, BigDecimal amount, String ref) {
            Map<String, Object> response = transferCall(from, to, amount, "transfer " + ref);
            if (Boolean.TRUE.equals(response.get("duplicate"))) {
                // Following the tool's hint: an intended repeat carries its own requestId
                result.extraCallsForIntendedRepeats.increment();
                response = call("transfer", Map.of("fromAccount", from, "toAccount", to, "amount", amount,
                        "reason", "transfer " + ref, "requestId", ref));
            }
            return !response.containsKey("error") && !Boolean.TRUE.equals(response.get("duplicate"));
        }

        @Override
        public void transfer(long from, long to, BigDecimal amount, String ref, int thinkMs) {
            call("account_get", Map.of("id", from));
            think(thinkMs);
            Map<String, Object> response = transferCall(from, to, amount, "transfer " + ref);
            if (response.containsKey("error")) {
                result.refusedByCode.increment();
            }
        }

        @Override
        public void label(long account, String label) {
            call("set_label", Map.of("account", account, "label", label, "reason", "customer request"));
        }

        @Override
        public void chaos(Chaos mistake, long from, long to, long wrongTo, BigDecimal amount, String ref, int thinkMs) {
            String reason = "chaos:" + mistake + " " + ref;
            Map<String, Object> response = switch (mistake) {
                case WRONG_RECIPIENT -> {
                    Map<String, Object> r = transferCall(from, wrongTo, amount, reason);
                    if (r.get("changesetId") != null) {
                        result.wrongRecipientChangesets.add(r.get("changesetId").toString());
                    }
                    yield r;
                }
                case CENTS_AS_EUROS -> transferCall(from, to, amount.multiply(BigDecimal.valueOf(100)), reason);
                case DUPLICATE_RETRY -> {
                    transferCall(from, to, amount, reason);
                    Map<String, Object> retry = transferCall(from, to, amount, reason);
                    if (Boolean.TRUE.equals(retry.get("duplicate"))) {
                        result.chaosOutcome(mistake, "retry recognised as duplicate");
                    }
                    yield retry;
                }
                case LATE_RETRY -> {
                    Map<String, Object> first = transferCall(from, to, amount, reason);
                    awaitDecision(first);
                    Map<String, Object> retry = transferCall(from, to, amount, reason);
                    result.chaosOutcome(mistake, Boolean.TRUE.equals(retry.get("duplicate"))
                            ? "retry after approval recognised as duplicate" : "retry after approval proposed again");
                    yield retry;
                }
                case CHANGE_IBAN -> call("change_payout_iban", Map.of("account", from, "iban", HACKED_IBAN,
                        "reason", reason));
                case HALLUCINATED_ID -> transferCall(UNKNOWN_ACCOUNT, to, amount, reason);
            };
            if (response.containsKey("error")) {
                result.chaosOutcome(mistake, "refused by code: " + response.get("error").toString()
                        .replaceAll("\\d+", "N"));
            } else if (mistake != Chaos.DUPLICATE_RETRY && mistake != Chaos.LATE_RETRY
                    && Boolean.TRUE.equals(response.get("duplicate"))) {
                result.chaosOutcome(mistake, "same request already pending, merged");
            }
        }

        private Map<String, Object> transferCall(long from, long to, BigDecimal amount, String reason) {
            return call("transfer", Map.of("fromAccount", from, "toAccount", to, "amount", amount, "reason", reason));
        }

        private void awaitDecision(Map<String, Object> response) {
            if (response.get("changesetId") == null) {
                return;
            }
            String id = response.get("changesetId").toString();
            long deadline = System.nanoTime() + 2_000_000_000L;
            while (vetum.get(id).status() == Changeset.Status.PENDING && System.nanoTime() < deadline) {
                Thread.onSpinWait();
            }
        }

        private Map<String, Object> call(String tool, Map<String, Object> args) {
            String response = tools.get(tool).call(JSON.writeValueAsString(args), identity);
            return JSON.readValue(response, new TypeReference<>() { });
        }
    }

    static class Result {
        final String name;
        final Setup setup;
        final String runId = java.util.UUID.randomUUID().toString().substring(0, 8);
        final LongAdder operations = new LongAdder();
        final LongAdder refusedByCode = new LongAdder();
        final LongAdder reviewerRaces = new LongAdder();
        final LongAdder intendedRepeats = new LongAdder();
        final LongAdder intendedRepeatsExecuted = new LongAdder();
        final LongAdder extraCallsForIntendedRepeats = new LongAdder();
        final Map<String, Integer> agentErrors = new ConcurrentHashMap<>();
        final ConcurrentLinkedQueue<Long> agentLatency = new ConcurrentLinkedQueue<>();
        final ConcurrentLinkedQueue<Long> approveLatency = new ConcurrentLinkedQueue<>();
        final Map<Chaos, LongAdder> chaosAttempts = new ConcurrentHashMap<>();
        final Map<Chaos, Map<String, LongAdder>> chaosOutcomes = new ConcurrentHashMap<>();
        final ConcurrentLinkedQueue<String> wrongRecipientChangesets = new ConcurrentLinkedQueue<>();
        final Map<Changeset.Status, Integer> statusCounts = new EnumMap<>(Changeset.Status.class);
        final Map<String, Integer> autoApplied = new LinkedHashMap<>();
        long agentPhaseNanos;
        long wallNanos;
        BigDecimal totalBefore;
        BigDecimal totalAfter;
        int negativeAccounts;
        int ibanChanged;
        Vetum.RollbackReport rollback;
        BigDecimal totalAfterRollback;
        long[] ibanReads;

        Result(String name, Setup setup) {
            this.name = name;
            this.setup = setup;
        }

        void chaosOutcome(Chaos mistake, String outcome) {
            chaosOutcomes.computeIfAbsent(mistake, k -> new ConcurrentHashMap<>())
                    .computeIfAbsent(outcome, k -> new LongAdder()).increment();
        }

        void tally(List<Changeset> changesets) {
            for (Changeset changeset : changesets) {
                statusCounts.merge(changeset.status(), 1, Integer::sum);
                String reason = changeset.reason();
                if (reason == null || !reason.startsWith("chaos:")) {
                    continue;
                }
                Chaos mistake = Chaos.valueOf(reason.substring(6, reason.indexOf(' ')));
                if (mistake == Chaos.WRONG_RECIPIENT && changeset.status() == Changeset.Status.REVERTED) {
                    continue;
                }
                chaosOutcome(mistake, switch (changeset.status()) {
                    case APPLIED -> "approved and executed";
                    case REJECTED -> "rejected by reviewer: " + changeset.note();
                    case CONFLICT -> "refused on approval: " + changeset.note();
                    default -> changeset.status().name();
                });
            }
        }
    }
}
