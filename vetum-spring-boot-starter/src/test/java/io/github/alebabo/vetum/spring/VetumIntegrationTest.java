package io.github.alebabo.vetum.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.alebabo.vetum.core.Changeset;
import io.github.alebabo.vetum.spring.testapp.PurchasePrice;
import io.github.alebabo.vetum.spring.testapp.PurchasePriceRepository;
import io.github.alebabo.vetum.spring.testapp.Supplier;
import io.github.alebabo.vetum.spring.testapp.SupplierRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(classes = io.github.alebabo.vetum.spring.testapp.TestApp.class)
class VetumIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    AgentTools tools;
    @Autowired
    Vetum vetum;
    @Autowired
    SupplierRepository suppliers;
    @Autowired
    PurchasePriceRepository prices;

    Supplier acme;
    PurchasePrice bolt;

    @BeforeEach
    void seed() {
        prices.deleteAll();
        suppliers.deleteAll();
        acme = suppliers.save(new Supplier("ACME", "DE89370400440532013000", "late payer", "DE"));
        bolt = prices.save(new PurchasePrice(acme, "M8x20", new BigDecimal("0.12"), "EUR", LocalDate.of(2026, 1, 1)));
        prices.save(new PurchasePrice(acme, "M8x30", new BigDecimal("0.15"), "EUR", LocalDate.of(2026, 1, 1)));
        prices.save(new PurchasePrice(acme, "M8x40", new BigDecimal("0.18"), "EUR", LocalDate.of(2026, 1, 1)));
    }

    @Test
    void generatesReadToolsForAllAndWriteToolsOnlyWhereAllowed() {
        assertThat(Arrays.stream(tools.getToolCallbacks()).map(t -> t.getToolDefinition().name()))
                .contains("vetum_describe", "vetum_changeset", "supplier_get", "supplier_list",
                        "price_get", "price_list", "price_propose_update", "price_propose_create",
                        "price_propose_delete")
                .doesNotContain("supplier_propose_update")
                .noneMatch(name -> name.contains("approve"));
    }

    @Test
    void readsAreMaskedAndHiddenFieldsAreInvisible() {
        Map<String, Object> supplier = call("supplier_get", Map.of("id", acme.getId()));

        assertThat(supplier).containsEntry("name", "ACME").containsEntry("iban", "***").doesNotContainKey("internalNote");
        assertThat(call("vetum_describe", Map.of()).toString()).doesNotContain("internalNote");
    }

    @Test
    void filteringOnMaskedFieldIsRefused() {
        Map<String, Object> result = call("supplier_list", Map.of("filters", Map.of("iban", "DE89370400440532013000")));

        assertThat(result.get("error").toString()).contains("cannot be used as a filter");
    }

    @Test
    void listIsCappedAndPaginates() {
        Map<String, Object> page = call("price_list", Map.of("filters", Map.of("supplier", acme.getId()), "limit", 50));

        assertThat((java.util.List<?>) page.get("rows")).hasSize(2);
        assertThat(page).containsEntry("hasMore", true).containsEntry("nextOffset", 2);
    }

    @Test
    void proposalDoesNotWriteUntilApprovedAndCanBeReverted() {
        Map<String, Object> proposal = call("price_propose_update", Map.of(
                "id", bolt.getId(), "changes", Map.of("price", 0.11), "reason", "new quote"));
        String id = proposal.get("changesetId").toString();

        assertThat(proposal.get("status")).isEqualTo("PENDING");
        assertThat(proposal.get("diff").toString()).contains("price: 0.12 -> 0.11");
        assertThat(priceOfBolt()).isEqualByComparingTo("0.12");

        assertThat(vetum.approve(id).status()).isEqualTo(Changeset.Status.APPLIED);
        assertThat(priceOfBolt()).isEqualByComparingTo("0.11");

        Changeset revert = vetum.revert(id);
        assertThat(revert.status()).isEqualTo(Changeset.Status.APPLIED);
        assertThat(vetum.get(id).status()).isEqualTo(Changeset.Status.REVERTED);
        assertThat(priceOfBolt()).isEqualByComparingTo("0.12");
        assertThat(vetum.verify()).isEqualTo(-1);
    }

    @Test
    void approvalAfterConcurrentEditBecomesConflict() {
        String id = call("price_propose_update", Map.of(
                "id", bolt.getId(), "changes", Map.of("price", "0.11"), "reason", "new quote"))
                .get("changesetId").toString();

        PurchasePrice current = prices.findById(bolt.getId()).orElseThrow();
        current.setPrice(new BigDecimal("0.13"));
        prices.save(current);

        Changeset result = vetum.approve(id);
        assertThat(result.status()).isEqualTo(Changeset.Status.CONFLICT);
        assertThat(result.note()).contains("price is now 0.13, expected 0.12");
        assertThat(priceOfBolt()).isEqualByComparingTo("0.13");
    }

    @Test
    void readOnlyAndUnknownFieldsAreRefused() {
        int changesetsBefore = vetum.all().size();
        assertThat(call("price_propose_update", Map.of("id", bolt.getId(), "changes", Map.of("currency", "USD"),
                "reason", "x")).get("error").toString()).contains("not writable");
        assertThat(call("price_propose_update", Map.of("id", bolt.getId(), "changes", Map.of("discount", 5),
                "reason", "x")).get("error").toString()).contains("Unknown field");
        assertThat(vetum.all()).hasSize(changesetsBefore);
    }

    @Test
    void createdRowAppearsOnApprovalAndDisappearsOnRevert() {
        long before = prices.count();
        String id = call("price_propose_create", Map.of("values", Map.of("supplier", acme.getId(),
                "partNumber", "M10x20", "price", "0.25", "validFrom", "2026-07-01"), "reason", "new part"))
                .get("changesetId").toString();
        assertThat(prices.count()).isEqualTo(before);

        vetum.approve(id);
        assertThat(prices.count()).isEqualTo(before + 1);

        vetum.revert(id);
        assertThat(prices.count()).isEqualTo(before);
    }

    private BigDecimal priceOfBolt() {
        return prices.findById(bolt.getId()).orElseThrow().getPrice();
    }

    private Map<String, Object> call(String toolName, Map<String, Object> args) {
        ToolCallback tool = Arrays.stream(tools.getToolCallbacks())
                .filter(t -> t.getToolDefinition().name().equals(toolName)).findFirst().orElseThrow();
        return JSON.readValue(tool.call(JSON.writeValueAsString(args)), new TypeReference<>() { });
    }
}
