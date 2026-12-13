package io.github.alebabo.vetum.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ChangesetHasherTest {

    private static Change priceChange(String from, String to) {
        return new Change("PurchasePrice", 42L, Change.Type.UPDATE,
                Map.of("price", new BigDecimal(from)), Map.of("price", new BigDecimal(to)));
    }

    private static Changeset pending(String id, Change... changes) {
        return Changeset.proposed(id, "agent", "test", Instant.EPOCH, List.of(changes), null);
    }

    @Test
    void hashIgnoresNumericScaleAndFieldOrder() {
        String a = ChangesetHasher.hash(ChangesetHasher.GENESIS, List.of(priceChange("12.50", "11.9")));
        String b = ChangesetHasher.hash(ChangesetHasher.GENESIS, List.of(priceChange("12.5", "11.90")));

        assertThat(a).isEqualTo(b).hasSize(64);
    }

    @Test
    void hashDependsOnPreviousHash() {
        List<Change> changes = List.of(priceChange("1", "2"));

        assertThat(ChangesetHasher.hash(ChangesetHasher.GENESIS, changes))
                .isNotEqualTo(ChangesetHasher.hash("a".repeat(64), changes));
    }

    @Test
    void storeBuildsVerifiableChain() {
        InMemoryChangesetStore store = new InMemoryChangesetStore();
        store.append(pending("1", priceChange("1", "2")));
        store.append(pending("2", priceChange("2", "3")));
        store.updateStatus("1", Changeset.Status.APPLIED, null, null, Instant.EPOCH);

        assertThat(ChangesetHasher.firstBrokenLink(store.all())).isEqualTo(-1);
        assertThat(store.find("2").orElseThrow().previousHash()).isEqualTo(store.find("1").orElseThrow().hash());
    }

    @Test
    void tamperingIsDetectedAtTheEditedChangeset() {
        InMemoryChangesetStore store = new InMemoryChangesetStore();
        store.append(pending("1", priceChange("1", "2")));
        store.append(pending("2", priceChange("2", "3")));
        store.append(pending("3", priceChange("3", "4")));

        List<Changeset> chain = new java.util.ArrayList<>(store.all());
        Changeset second = chain.get(1);
        chain.set(1, new Changeset(second.id(), second.agent(), second.reason(), second.createdAt(),
                List.of(priceChange("2", "999")), second.status(), second.hash(), second.previousHash(),
                null, null, null, null, null));

        assertThat(ChangesetHasher.firstBrokenLink(chain)).isEqualTo(1);
    }
}
