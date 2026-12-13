package io.github.alebabo.vetum.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.alebabo.vetum.core.AccessLog;
import io.github.alebabo.vetum.core.Changeset;
import io.github.alebabo.vetum.spring.testapp.PurchasePrice;
import io.github.alebabo.vetum.spring.testapp.PurchasePriceRepository;
import io.github.alebabo.vetum.spring.testapp.Supplier;
import io.github.alebabo.vetum.spring.testapp.SupplierRepository;
import io.github.alebabo.vetum.spring.testapp.TestApp;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(classes = TestApp.class, properties = {
        "vetum.access-log.path=build/access-test.log",
        "vetum.critical-log.path=build/access-test-critical.log"})
class AccessLogAndRollbackIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Path LOG = Path.of("build/access-test.log");
    private static final String IBAN = "DE89370400440532013000";

    @Autowired
    AgentTools tools;
    @Autowired
    Vetum vetum;
    @Autowired
    AccessLog accessLog;
    @Autowired
    VetumController controller;
    @Autowired
    SupplierRepository suppliers;
    @Autowired
    PurchasePriceRepository prices;

    Supplier acme;
    PurchasePrice first;
    PurchasePrice second;

    @BeforeEach
    void seed() throws IOException {
        Files.deleteIfExists(LOG);
        prices.deleteAll();
        suppliers.deleteAll();
        acme = suppliers.save(new Supplier("ACME", IBAN, "note", "DE"));
        first = prices.save(new PurchasePrice(acme, "M8x20", new BigDecimal("1.00"), "EUR", LocalDate.of(2026, 1, 1)));
        second = prices.save(new PurchasePrice(acme, "M8x30", new BigDecimal("1.00"), "EUR", LocalDate.of(2026, 1, 1)));
    }

    @Test
    void agentReadOfAccessLoggedFieldIsLogged() throws IOException {
        call("supplier_get", Map.of("id", acme.getId(), "reason", "check contact"), "reader-1");

        assertThat(logLines()).hasSize(2).anySatisfy(line -> assertThat(line).contains("\"event\":\"READ\"",
                "\"agent\":\"reader-1\"", "\"session\":\"session-1\"", "\"tool\":\"supplier_get\"",
                "\"reason\":\"check contact\"", "\"entity\":\"Supplier\"", "\"field\":\"name\"",
                "\"withheld\":false", "\"whyLogged\":\"contact\""));
        assertThat(controller.activity("reader-1").reads()).hasSize(2)
                .allSatisfy(e -> assertThat(e.id()).isEqualTo(acme.getId()));
    }

    @Test
    void maskedFieldIsLoggedAsWithheldWithoutItsValue() throws IOException {
        call("supplier_get", Map.of("id", acme.getId()), "reader-2");
        call("supplier_list", Map.of(), "reader-2");

        assertThat(logLines()).hasSize(4)
                .filteredOn(line -> line.contains("\"field\":\"iban\""))
                .hasSize(2)
                .allSatisfy(line -> assertThat(line).contains("\"withheld\":true", "\"whyLogged\":\"PII\""));
        assertThat(Files.readString(LOG)).doesNotContain(IBAN).doesNotContain("ACME");
    }

    @Test
    void internalReadsAreNotLogged() throws IOException {
        suppliers.findById(acme.getId()).orElseThrow();
        suppliers.findAll();

        assertThat(logLines()).isEmpty();
    }

    @Test
    void rollbackRevertsOneAgentsChangesAndLeavesOthersAlone() {
        String renameA = action("rename_part", Map.of("priceId", first.getId(), "partNumber", "A"), "rogue");
        String renameB = action("rename_part", Map.of("priceId", first.getId(), "partNumber", "B"), "rogue");
        String raise = action("raise_price", Map.of("priceId", second.getId(), "by", 0.5), "rogue");
        vetum.approve(raise);
        String other = action("rename_part", Map.of("priceId", second.getId(), "partNumber", "Z"), "careful");

        assertThat(controller.activity("rogue").changesets()).hasSize(3);
        Vetum.RollbackReport report = controller.rollback("rogue", null);

        assertThat(report.reverted()).containsExactly(raise, renameB, renameA);
        assertThat(report.failed()).isEmpty();
        assertThat(prices.findById(first.getId()).orElseThrow()).extracting("partNumber").isEqualTo("M8x20");
        PurchasePrice secondNow = prices.findById(second.getId()).orElseThrow();
        assertThat(secondNow.getPrice()).isEqualByComparingTo("1.00");
        assertThat(secondNow).extracting("partNumber").isEqualTo("Z");
        assertThat(vetum.get(other).status()).isEqualTo(Changeset.Status.APPLIED);
        assertThat(vetum.verify()).isEqualTo(-1);
    }

    @Test
    void rollbackUndoesInReverseOfApprovalNotProposal() {
        String raiseFirst = action("raise_price", Map.of("priceId", first.getId(), "by", 1), "agent/slow");
        String raiseSecond = action("raise_price", Map.of("priceId", second.getId(), "by", 2), "agent/slow");
        vetum.approve(raiseSecond);
        vetum.approve(raiseFirst);

        Vetum.RollbackReport report = controller.rollback("agent/slow", null);

        assertThat(report.reverted()).containsExactly(raiseFirst, raiseSecond);
        assertThat(prices.findById(first.getId()).orElseThrow().getPrice()).isEqualByComparingTo("1.00");
        assertThat(prices.findById(second.getId()).orElseThrow().getPrice()).isEqualByComparingTo("1.00");
    }

    @Test
    void rollbackReportsConflictAndContinues() {
        String rename = action("rename_part", Map.of("priceId", first.getId(), "partNumber", "X"), "rogue-2");
        String raise = action("raise_price", Map.of("priceId", first.getId(), "by", 1), "rogue-2");
        vetum.approve(raise);
        PurchasePrice moved = prices.findById(first.getId()).orElseThrow();
        moved.setPrice(new BigDecimal("0.50"));
        prices.save(moved);

        Vetum.RollbackReport report = vetum.rollback("rogue-2", null);

        assertThat(report.failed()).containsOnlyKeys(raise);
        assertThat(report.failed().get(raise)).contains("Price must stay positive");
        assertThat(report.reverted()).containsExactly(rename);
        assertThat(vetum.get(raise).status()).isEqualTo(Changeset.Status.APPLIED);
        assertThat(prices.findById(first.getId()).orElseThrow()).extracting("partNumber").isEqualTo("M8x20");
    }

    private String action(String tool, Map<String, Object> args, String agent) {
        Map<String, Object> withReason = new java.util.HashMap<>(args);
        withReason.put("reason", "test");
        return call(tool, withReason, agent).get("changesetId").toString();
    }

    private List<String> logLines() throws IOException {
        return Files.exists(LOG) ? Files.readAllLines(LOG) : List.of();
    }

    private Map<String, Object> call(String toolName, Map<String, Object> args, String agent) {
        ToolCallback tool = Arrays.stream(tools.getToolCallbacks())
                .filter(t -> t.getToolDefinition().name().equals(toolName)).findFirst().orElseThrow();
        String response = tool.call(JSON.writeValueAsString(args), new ToolContext(Map.of(
                AgentTools.AGENT_CONTEXT_KEY, agent, AgentTools.SESSION_CONTEXT_KEY, "session-1")));
        return JSON.readValue(response, new TypeReference<>() { });
    }
}
