package io.github.alebabo.vetum.spring;

import static org.assertj.core.api.Assertions.assertThat;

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

@SpringBootTest(classes = TestApp.class, properties = "vetum.critical-log.path=build/action-test-critical.log")
class AgentActionIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Path LOG = Path.of("build/action-test-critical.log");

    @Autowired
    AgentTools tools;
    @Autowired
    Vetum vetum;
    @Autowired
    SupplierRepository suppliers;
    @Autowired
    PurchasePriceRepository prices;

    PurchasePrice bolt;

    @BeforeEach
    void seed() throws IOException {
        Files.deleteIfExists(LOG);
        prices.deleteAll();
        suppliers.deleteAll();
        Supplier acme = suppliers.save(new Supplier("ACME", "DE89370400440532013000", "note", "DE"));
        bolt = prices.save(new PurchasePrice(acme, "M8x20", new BigDecimal("1.00"), "EUR", LocalDate.of(2026, 1, 1)));
    }

    @Test
    void criticalActionWaitsForApprovalAndIsLogged() throws IOException {
        Map<String, Object> result = call("raise_price", Map.of("priceId", bolt.getId(), "by", 0.5, "reason", "index"));

        assertThat(result.get("status")).isEqualTo("PENDING");
        assertThat(price()).isEqualByComparingTo("1.00");
        assertThat(logLines()).singleElement().satisfies(line -> assertThat(line)
                .contains("\"event\":\"PROPOSED\"", "\"field\":\"price\"", "\"whyCritical\":\"money\"",
                        "\"action\":\"raise_price\""));
    }

    @Test
    void approvalReexecutesTheActionOnCurrentData() {
        String id = call("raise_price", Map.of("priceId", bolt.getId(), "by", 0.5, "reason", "index"))
                .get("changesetId").toString();
        PurchasePrice current = prices.findById(bolt.getId()).orElseThrow();
        current.setPrice(new BigDecimal("2.00"));
        prices.save(current);

        assertThat(vetum.approve(id).status()).isEqualTo(Changeset.Status.APPLIED);
        assertThat(price()).isEqualByComparingTo("2.50");
    }

    @Test
    void actionValidationRunsAgainOnApproval() {
        String id = call("raise_price", Map.of("priceId", bolt.getId(), "by", 1, "reason", "x"))
                .get("changesetId").toString();
        vetum.approve(id);
        PurchasePrice current = prices.findById(bolt.getId()).orElseThrow();
        current.setPrice(new BigDecimal("0.50"));
        prices.save(current);

        Changeset undo = vetum.revert(id);
        assertThat(undo.status()).isEqualTo(Changeset.Status.CONFLICT);
        assertThat(undo.note()).contains("Price must stay positive");
        assertThat(vetum.get(id).status()).isEqualTo(Changeset.Status.APPLIED);
    }

    @Test
    void undoCallsTheCompensatingMethodEvenAfterOtherChanges() throws IOException {
        String id = call("raise_price", Map.of("priceId", bolt.getId(), "by", 0.5, "reason", "index"))
                .get("changesetId").toString();
        vetum.approve(id);
        PurchasePrice current = prices.findById(bolt.getId()).orElseThrow();
        current.setPrice(current.getPrice().add(new BigDecimal("3")));
        prices.save(current);

        assertThat(vetum.revert(id).status()).isEqualTo(Changeset.Status.APPLIED);
        assertThat(price()).isEqualByComparingTo("4.00");
        assertThat(logLines()).anyMatch(l -> l.contains("\"event\":\"REVERTED\""))
                .anyMatch(l -> l.contains("\"event\":\"APPLIED\"") && l.contains("raise_price.undo"));
    }

    @Test
    void nonCriticalActionAppliesAtOnceWithoutLogEntry() throws IOException {
        Map<String, Object> result = call("rename_part", Map.of("priceId", bolt.getId(), "partNumber", "M8x25",
                "reason", "typo"));

        assertThat(result.get("status")).isEqualTo("APPLIED");
        assertThat(prices.findById(bolt.getId()).orElseThrow()).extracting("partNumber").isEqualTo("M8x25");
        assertThat(logLines()).isEmpty();
    }

    @Test
    void retriesDoNotCreateSecondProposal() {
        Map<String, Object> args = Map.of("priceId", bolt.getId(), "by", 0.5, "reason", "index");
        Map<String, Object> first = call("raise_price", args);
        Map<String, Object> retry = call("raise_price", args);

        assertThat(retry).containsEntry("duplicate", true).containsEntry("changesetId", first.get("changesetId"));

        Map<String, Object> keyed = Map.of("priceId", bolt.getId(), "by", 0.7, "reason", "x", "requestId", "req-1");
        String keyedId = call("raise_price", keyed).get("changesetId").toString();
        vetum.approve(keyedId);
        assertThat(call("raise_price", keyed)).containsEntry("duplicate", true).containsEntry("changesetId", keyedId);
    }

    @Test
    void retryAfterApprovalDoesNotRunAgain() {
        Map<String, Object> args = Map.of("priceId", bolt.getId(), "by", 0.5, "reason", "index");
        String id = call("raise_price", args).get("changesetId").toString();
        vetum.approve(id);

        Map<String, Object> retry = call("raise_price", args);

        assertThat(retry).containsEntry("duplicate", true).containsEntry("changesetId", id);
        assertThat(retry.get("note").toString()).contains("new requestId");
        assertThat(price()).isEqualByComparingTo("1.50");
    }

    @Test
    void retryWithDifferentlyWrittenNumberIsRecognised() {
        String id = call("raise_price", Map.of("priceId", bolt.getId(), "by", 0.5, "reason", "index"))
                .get("changesetId").toString();

        Map<String, Object> retry = call("raise_price", Map.of("priceId", String.valueOf(bolt.getId()),
                "by", "0.50", "reason", "index, retried"));

        assertThat(retry).containsEntry("duplicate", true).containsEntry("changesetId", id);
    }

    @Test
    void intendedRepeatWithNewRequestIdRuns() {
        Map<String, Object> args = Map.of("priceId", bolt.getId(), "by", 0.5, "reason", "index");
        vetum.approve(call("raise_price", args).get("changesetId").toString());

        Map<String, Object> again = call("raise_price", Map.of("priceId", bolt.getId(), "by", 0.5,
                "reason", "second index step", "requestId", "step-2"));
        vetum.approve(again.get("changesetId").toString());

        assertThat(again).doesNotContainKey("duplicate");
        assertThat(price()).isEqualByComparingTo("2.00");
    }

    @Test
    void identicalRequestsFromDifferentAgentsAreNotMerged() {
        Map<String, Object> args = Map.of("priceId", bolt.getId(), "by", 0.5, "reason", "index");
        Object first = call("raise_price", args, "agent-a").get("changesetId");
        Object second = call("raise_price", args, "agent-b").get("changesetId");

        assertThat(second).isNotEqualTo(first);
        assertThat(vetum.get(second.toString()).agent()).isEqualTo("agent-b");
    }

    @Test
    void codeValidationErrorsGoBackToTheAgent() {
        assertThat(call("raise_price", Map.of("priceId", 999_999, "by", 1, "reason", "x")).get("error").toString())
                .contains("does not exist");
    }

    private BigDecimal price() {
        return prices.findById(bolt.getId()).orElseThrow().getPrice();
    }

    private List<String> logLines() throws IOException {
        return Files.exists(LOG) ? Files.readAllLines(LOG) : List.of();
    }

    private Map<String, Object> call(String toolName, Map<String, Object> args) {
        return call(toolName, args, "agent");
    }

    private Map<String, Object> call(String toolName, Map<String, Object> args, String agent) {
        ToolCallback tool = Arrays.stream(tools.getToolCallbacks())
                .filter(t -> t.getToolDefinition().name().equals(toolName)).findFirst().orElseThrow();
        String response = tool.call(JSON.writeValueAsString(args),
                new ToolContext(Map.of(AgentTools.AGENT_CONTEXT_KEY, agent)));
        return JSON.readValue(response, new TypeReference<>() { });
    }
}
