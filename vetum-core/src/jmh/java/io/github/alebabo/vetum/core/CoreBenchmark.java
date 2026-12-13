package io.github.alebabo.vetum.core;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

/**
 * Per-operation cost of the pure-Java parts a banking transfer goes through: two account rows
 * with six fields each.
 */
@State(Scope.Thread)
public class CoreBenchmark {

    private final FieldPolicy policy = new FieldPolicy(Set.of("iban"), Set.of(), Set.of("owner", "currency"));
    private Map<String, Object> row;
    private List<Change> transfer;
    private Changeset changeset;
    private InMemoryChangesetStore store;

    @Setup(Level.Iteration)
    public void setUp() {
        row = account(1L, "10000.00", 3L);
        transfer = List.of(
                new Change("Account", 1L, Change.Type.UPDATE, account(1L, "10000.00", 3L), account(1L, "9850.00", 4L)),
                new Change("Account", 2L, Change.Type.UPDATE, account(2L, "500.00", 7L), account(2L, "650.00", 8L)));
        changeset = new Changeset("id", "agent", "transfer", Instant.EPOCH, transfer, Changeset.Status.PENDING,
                "h", "p", null, null, null, null, null);
        store = new InMemoryChangesetStore();
    }

    private static Map<String, Object> account(long id, String balance, long version) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("id", id);
        values.put("version", version);
        values.put("iban", "DE89370400440532013000");
        values.put("owner", "Customer " + id);
        values.put("balance", new BigDecimal(balance));
        values.put("currency", "EUR");
        return values;
    }

    @Benchmark
    public Map<String, Object> redactRow() {
        return policy.redact(row);
    }

    @Benchmark
    public String hashTransfer() {
        return ChangesetHasher.hash(ChangesetHasher.GENESIS, transfer);
    }

    @Benchmark
    public List<String> changedFields() {
        return transfer.get(0).changedFields();
    }

    @Benchmark
    public String renderDiff() {
        return DiffRenderer.render(changeset, entity -> policy);
    }

    @Benchmark
    public Changeset appendToStore() {
        return store.append(Changeset.proposed(UUID.randomUUID().toString(), "agent", "transfer", Instant.EPOCH,
                transfer, null));
    }
}
