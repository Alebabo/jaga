package io.github.alebabo.vetum.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ChangeAndPolicyTest {

    private final FieldPolicy policy = new FieldPolicy(Set.of("iban"), Set.of("internalNote"), Set.of("createdAt"));

    @Test
    void inverseOfInverseIsOriginal() {
        Change insert = new Change("Supplier", 1L, Change.Type.INSERT, Map.of(), Map.of("name", "ACME"));

        assertThat(insert.inverse().type()).isEqualTo(Change.Type.DELETE);
        assertThat(insert.inverse().before()).containsEntry("name", "ACME");
        assertThat(insert.inverse().inverse()).isEqualTo(insert);
    }

    @Test
    void changedFieldsIgnoresScaleOnlyDifferences() {
        Change change = new Change("PurchasePrice", 1L, Change.Type.UPDATE,
                Map.of("price", new BigDecimal("10.0"), "currency", "EUR"),
                Map.of("price", new BigDecimal("10.00"), "currency", "USD"));

        assertThat(change.changedFields()).containsExactly("currency");
    }

    @Test
    void redactMasksAndHides() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("name", "ACME");
        row.put("iban", "DE89370400440532013000");
        row.put("internalNote", "late payer");

        assertThat(policy.redact(row)).containsExactly(Map.entry("name", "ACME"), Map.entry("iban", FieldPolicy.MASK));
    }

    @Test
    void protectedFieldsAreNotWritable() {
        policy.checkWritable("name");
        for (String field : List.of("iban", "internalNote", "createdAt")) {
            assertThatThrownBy(() -> policy.checkWritable(field)).isInstanceOf(PolicyViolationException.class);
        }
    }

    @Test
    void diffShowsOnlyChangedVisibleFields() {
        Change change = new Change("Supplier", 7L, Change.Type.UPDATE,
                Map.of("name", "ACME", "iban", "DE1", "internalNote", "a"),
                Map.of("name", "ACME GmbH", "iban", "DE2", "internalNote", "b"));
        Changeset changeset = new Changeset("cs-1", "agent", "rename supplier", Instant.EPOCH, List.of(change),
                Changeset.Status.PENDING, "h", "p", null, null, null, null, null);

        String diff = DiffRenderer.render(changeset, entity -> policy);

        assertThat(diff)
                .contains("UPDATE Supplier#7", "name: ACME -> ACME GmbH", "iban: *** -> ***")
                .doesNotContain("internalNote", "DE1", "DE2");
    }
}
