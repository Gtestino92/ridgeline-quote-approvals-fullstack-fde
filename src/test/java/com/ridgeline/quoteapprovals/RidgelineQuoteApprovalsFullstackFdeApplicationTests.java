package com.ridgeline.quoteapprovals;

import com.ridgeline.quoteapprovals.draft.DraftImport;
import com.ridgeline.quoteapprovals.stock.StockHttpStub;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:foundation-bootstrap")
class RidgelineQuoteApprovalsFullstackFdeApplicationTests {
    private static final Path SAMPLE_DRAFTS = Path.of("data-pack/draft_quotes.json");
    private static final AtomicInteger STOCK_REQUESTS = new AtomicInteger();
    private static final AtomicReference<String> FAILED_BATCH = new AtomicReference<>();
    private static final StockHttpStub STOCK = new StockHttpStub(exchange -> {
        try (exchange) {
            STOCK_REQUESTS.incrementAndGet();
            String query = exchange.getRequestURI().getQuery();
            FAILED_BATCH.compareAndSet(null, query);
            boolean unavailable = query.equals(FAILED_BATCH.get());
            String payload = unavailable ? "{\"error\":\"service_unavailable\"}" : "{\"items\":[],\"not_found\":[]}";
            byte[] body = payload.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(unavailable ? 503 : 200, body.length);
            exchange.getResponseBody().write(body);
        }
    });

    @TempDir
    static Path directory;

    @Autowired
    private DraftImport importer;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private JsonMapper json;

    @DynamicPropertySource
    static void stockUrl(DynamicPropertyRegistry registry) {
        registry.add("ridgeline.stock.base-url", STOCK::baseUrl);
        registry.add("ridgeline.stock.initial-backoff", () -> "1ms");
        registry.add("ridgeline.output-path", () -> directory.resolve("routing-results.json"));
    }

    @AfterAll
    static void stopStock() {
        STOCK.close();
    }

    @Test
    void startupPersistsResultsAndAuditAndReimportKeepsTerminalState() throws IOException {
        Path output = directory.resolve("routing-results.json");
        String initial = Files.readString(output);
        JsonNode rows = json.readTree(initial);
        List<String> sampleIds = json.readTree(SAMPLE_DRAFTS.toFile()).get("drafts").valueStream()
                .map(draft -> draft.get("draft_id").asString()).toList();
        assertThat(rows.valueStream().map(row -> row.get("draft_id").asString()).toList()).containsExactlyElementsOf(sampleIds);
        assertThat(rows.get(0).get("status").asString()).isEqualTo("specialist_only");
        assertThat(rows.get(0).get("specialist_review_flags").get(0).get("line").isNull()).isTrue();
        assertThat(initial).contains("stock unavailable after retries", "\"net_total\" : 435.23",
                "\"effective_discount_pct\" : 8.00");
        assertThat(rows.get(5).get("approver_id").asString()).isEqualTo("U04");
        var duplicate = rows.get(9);
        assertThat(duplicate.get("status").asString()).isEqualTo("duplicate");
        assertThat(duplicate.get("duplicate_of").asString()).isEqualTo(sampleIds.get(1));
        assertThat(duplicate.get("net_total").isNull()).isTrue();
        assertThat(duplicate.get("effective_discount_pct").isNull()).isTrue();
        assertThat(duplicate.get("approver_id").isNull()).isTrue();
        assertThat(duplicate.get("specialist_review_flags").isEmpty()).isTrue();
        assertThat(status(sampleIds.get(0))).isEqualTo("PENDING_SPECIALIST");
        assertThat(status(sampleIds.get(9))).isNull();
        assertThat(auditDetail(sampleIds.get(5), "ROUTED"))
                .contains("\"primaryApproverId\":\"U02\"", "\"assignedApproverId\":\"U04\"", "2026-10-12");
        assertThat(jdbc.queryForList("""
                select actor_id, before_status, after_status from draft_audit_events
                where draft_id = ? and action = 'ROUTED'
                """, sampleIds.get(0))).singleElement().satisfies(row -> {
                    assertThat(row.get("ACTOR_ID")).isEqualTo("system");
                    assertThat(row.get("BEFORE_STATUS")).isNull();
                    assertThat(row.get("AFTER_STATUS")).isEqualTo("PENDING_SPECIALIST");
                });
        assertThat(jdbc.queryForObject("select received_at from draft_receipts where draft_id = ?",
                OffsetDateTime.class, sampleIds.get(0))).isCloseTo(OffsetDateTime.now(),
                within(1, ChronoUnit.MINUTES));

        jdbc.update("update draft_receipts set workflow_status = 'APPROVED' where draft_id = ?", sampleIds.get(0));
        jdbc.update("update draft_receipts set workflow_status = 'PENDING_APPROVER' where draft_id = ?", sampleIds.get(5));
        int audits = sampleAuditCount();
        int requests = STOCK_REQUESTS.get();
        var retryInput = json.readTree(SAMPLE_DRAFTS.toFile());
        ((ObjectNode) retryInput.get("drafts").get(0)).put("customer_id", "UNKNOWN");
        Path retryPath = Files.writeString(directory.resolve("retry.json"), json.writeValueAsString(retryInput));
        importer.run(retryPath, output);

        assertThat(Files.readString(output)).isEqualTo(initial);
        assertThat(status(sampleIds.get(0))).isEqualTo("APPROVED");
        assertThat(status(sampleIds.get(5))).isEqualTo("PENDING_APPROVER");
        assertThat(sampleAuditCount()).isEqualTo(audits).isEqualTo(20);
        assertThat(STOCK_REQUESTS.get()).isEqualTo(requests);
    }

    @Test
    void matchesCanonicalLinesAndTheMostRecentEligibleReceiptAcrossDuplicateChains() throws IOException {
        String normal = line(1, "Bearing", "2", "0.90") + "," + line(2, "Other", "1", "0.91");
        String rearranged = line(2, "Other", "1.00", "0.910") + "," + line(1, "Bearing", "2.0", "0.9");
        Path input = writeDrafts("synthetic.json",
                draft("T1", "2026-10-12T09:00:00-05:00", normal),
                draft("T2", "2026-10-13T14:00:00Z", rearranged),
                draft("T3", "2026-10-14T14:00:00Z", normal),
                draft("T4", "2026-10-15T14:00:00.000000001Z", normal),
                draft("T5", "2026-10-12T13:59:59.999999999Z", normal),
                draft("T6", "2026-10-15T14:00:00.000000001Z", rearranged),
                draft("T7", "2026-10-15T14:00:00.000000001Z", normal.replace("Bearing", "bearing")),
                draft("T8", "2026-10-15T15:00:00Z", normal));
        Path output = directory.resolve("synthetic-results.json");
        int requests = STOCK_REQUESTS.get();
        importer.run(input, output);
        JsonNode rows = json.readTree(output.toFile());

        assertThat(rows.valueStream().map(row -> row.get("status").asString()).toList()).containsExactly(
                "specialist_only", "duplicate", "duplicate", "specialist_only",
                "specialist_only", "duplicate", "specialist_only", "duplicate");
        assertThat(rows.get(2).get("duplicate_of").asString()).isEqualTo("T1");
        assertThat(rows.get(7).get("duplicate_of").asString()).isEqualTo("T4");
        assertThat(auditDetail("T8", "DUPLICATE_DETECTED")).contains("Matched draft T6", "original draft T4");
        assertThat(STOCK_REQUESTS.get() - requests).isEqualTo(4);
    }

    @Test
    void auditsAnInvalidDraftAndRetainsPreviousOutputWhileSavingValidDrafts() throws IOException {
        Path input = writeDrafts("mixed.json",
                draft("INVALID", "2026-10-12T14:00:00Z", line(1, "Part", "0", "0.90")),
                draft("VALID", "2026-10-12T14:00:00Z", line(1, "Part", "1", "0.90")));
        Path output = directory.resolve("mixed-results.json");
        Files.writeString(output, "previous output");

        importer.run(input, output);

        assertThat(Files.readString(output)).isEqualTo("previous output");
        assertThat(status("VALID")).isEqualTo("PENDING_SPECIALIST");
        assertThat(auditDetail("INVALID", "VALIDATION_FAILED")).contains("quantity must be positive");
    }

    @Test
    void retriesAnExportFailureUsingCommittedResults() throws IOException {
        Path input = writeDrafts("recover.json",
                draft("RECOVER", "2026-10-12T14:00:00Z", line(1, "Recovered", "1", "0.90")));
        Path blocked = Files.writeString(directory.resolve("blocked-parent"), "a file");

        assertThatThrownBy(() -> importer.run(input, blocked.resolve("routing.json"))).isInstanceOf(IOException.class);
        assertThat(status("RECOVER")).isEqualTo("PENDING_SPECIALIST");
        int requests = STOCK_REQUESTS.get();
        Path output = directory.resolve("recovered-results.json");
        importer.run(input, output);

        assertThat(json.readTree(output.toFile()).get(0).get("draft_id").asString()).isEqualTo("RECOVER");
        assertThat(STOCK_REQUESTS.get()).isEqualTo(requests);
        assertThat(jdbc.queryForObject("select count(*) from draft_audit_events where draft_id = 'RECOVER'",
                Integer.class)).isEqualTo(2);
    }

    private Integer sampleAuditCount() {
        return jdbc.queryForObject("select count(*) from draft_audit_events where draft_id like 'DQ-%'", Integer.class);
    }

    private String status(String draftId) {
        return jdbc.queryForObject("select workflow_status from draft_receipts where draft_id = ?", String.class, draftId);
    }

    private String auditDetail(String draftId, String action) {
        return jdbc.queryForObject("select detail from draft_audit_events where draft_id = ? and action = ?",
                String.class, draftId, action);
    }

    private Path writeDrafts(String file, String... drafts) throws IOException {
        return Files.writeString(directory.resolve(file), "{\"drafts\":[" + String.join(",", drafts) + "]}");
    }

    private static String draft(String id, String time, String lines) {
        return """
                {"draft_id":"%s","rfq_id":"RFQ-SYNTHETIC","customer_id":"C1002","prepared_by":"S01",
                 "created_at":"%s","proposed_discount_pct":0,"lines":[%s]}
                """.formatted(id, time, lines);
    }

    private static String line(int line, String description, String quantity, String confidence) {
        return """
                {"line":%d,"part_number":"RL104165","description":"%s","quantity":%s,
                 "unit":"EA","extraction_confidence":%s}
                """.formatted(line, description, quantity, confidence);
    }

}
