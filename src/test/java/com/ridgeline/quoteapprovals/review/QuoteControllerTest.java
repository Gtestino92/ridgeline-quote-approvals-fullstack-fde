package com.ridgeline.quoteapprovals.review;

import com.ridgeline.quoteapprovals.draft.DraftImport;
import com.ridgeline.quoteapprovals.stock.StockHttpStub;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureMockMvc
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:quote-review")
class QuoteControllerTest {
    private static final String ACTOR = "X-User-Id";
    private static final StockHttpStub STOCK = new StockHttpStub(exchange -> {
        try (exchange) {
            byte[] body = "{\"items\":[],\"not_found\":[]}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
        }
    });

    @TempDir
    static Path directory;
    @Autowired
    private MockMvc mvc;
    @Autowired
    private DraftImport importer;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("ridgeline.stock.base-url", STOCK::baseUrl);
        registry.add("ridgeline.output-path", () -> directory.resolve("routing-results.json"));
    }

    @AfterAll
    static void stopStock() {
        STOCK.close();
    }

    @Test
    void validatesIdentityAndScopesListsDetailsAndAudit() throws Exception {
        mvc.perform(get("/quotes")).andExpect(status().isUnauthorized());
        mvc.perform(post("/quotes/DQ-24101/approve")).andExpect(status().isUnauthorized());
        mvc.perform(get("/quotes").header(ACTOR, "UNKNOWN")).andExpect(status().isUnauthorized());
        mvc.perform(get("/quotes").header(ACTOR, "S01")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(9));
        mvc.perform(get("/quotes").param("status", "PENDING_SPECIALIST").header(ACTOR, "U01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].draftId", containsInAnyOrder("DQ-24102", "DQ-24107")));
        mvc.perform(get("/quotes/DQ-24102").header(ACTOR, "U01")).andExpect(status().isOk())
                .andExpect(jsonPath("$.approverId").value("U01"))
                .andExpect(jsonPath("$.pricedLines.length()").value(3));
        mvc.perform(get("/quotes/DQ-24102").header(ACTOR, "U04")).andExpect(status().isForbidden());
        mvc.perform(get("/quotes/DQ-24102/audit").header(ACTOR, "U04")).andExpect(status().isForbidden());
        mvc.perform(get("/quotes/DQ-24110").header(ACTOR, "S01")).andExpect(status().isNotFound());
        mvc.perform(post("/quotes/MISSING/reject").header(ACTOR, "S01")).andExpect(status().isNotFound());
        mvc.perform(get("/quotes").param("status", "UNKNOWN").header(ACTOR, "S01")).andExpect(status().isBadRequest());
    }

    @Test
    void allowsSpecialistApprovalToFinishSpecialistOnlyQuoteExactlyOnce() throws Exception {
        mvc.perform(post("/quotes/DQ-24101/approve").header(ACTOR, "U01")).andExpect(status().isForbidden());
        mvc.perform(post("/quotes/DQ-24101/approve").header(ACTOR, "S01")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.tier").value("SPECIALIST_ONLY"));
        mvc.perform(post("/quotes/DQ-24101/reject").header(ACTOR, "S02")).andExpect(status().isConflict());
        mvc.perform(get("/quotes/DQ-24101/audit").header(ACTOR, "S01")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[2].actorId").value("S01"))
                .andExpect(jsonPath("$[2].action").value("APPROVE"))
                .andExpect(jsonPath("$[2].beforeStatus").value("PENDING_SPECIALIST"))
                .andExpect(jsonPath("$[2].afterStatus").value("APPROVED"))
                .andExpect(jsonPath("$[2].occurredAt").isNotEmpty());
    }

    @Test
    void requiresSpecialistFirstAndOnlyTheAssignedBackupCanFinish() throws Exception {
        Path export = directory.resolve("routing-results.json");
        byte[] initial = Files.readAllBytes(export);
        mvc.perform(post("/quotes/DQ-24106/approve").header(ACTOR, "U04")).andExpect(status().isForbidden());
        mvc.perform(post("/quotes/DQ-24106/approve").header(ACTOR, "S01")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING_APPROVER"))
                .andExpect(jsonPath("$.tier").value("REGIONAL_MANAGER"))
                .andExpect(jsonPath("$.approverId").value("U04"));
        mvc.perform(post("/quotes/DQ-24106/approve").header(ACTOR, "U02")).andExpect(status().isForbidden());
        mvc.perform(post("/quotes/DQ-24106/reject").header(ACTOR, "S02")).andExpect(status().isForbidden());
        mvc.perform(post("/quotes/DQ-24106/approve").header(ACTOR, "U04")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));
        mvc.perform(get("/quotes").param("status", "APPROVED").header(ACTOR, "U04"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[*].draftId", containsInAnyOrder("DQ-24106")));
        mvc.perform(get("/quotes/DQ-24106/audit").header(ACTOR, "U04")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(4))
                .andExpect(jsonPath("$[2].actorId").value("S01"))
                .andExpect(jsonPath("$[2].afterStatus").value("PENDING_APPROVER"))
                .andExpect(jsonPath("$[3].actorId").value("U04"))
                .andExpect(jsonPath("$[3].beforeStatus").value("PENDING_APPROVER"))
                .andExpect(jsonPath("$[3].afterStatus").value("APPROVED"));
        assertThat(Files.readAllBytes(export)).isEqualTo(initial);
        importer.run(Path.of("data-pack/draft_quotes.json"), export);
        assertThat(Files.readAllBytes(export)).isEqualTo(initial);
        mvc.perform(get("/quotes/DQ-24106").header(ACTOR, "S01")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));
    }

    @Test
    void permitsRejectionByTheActorForEachPendingStage() throws Exception {
        mvc.perform(post("/quotes/DQ-24105/reject").header(ACTOR, "S02")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));
        mvc.perform(post("/quotes/DQ-24105/approve").header(ACTOR, "S01")).andExpect(status().isConflict());
        mvc.perform(post("/quotes/DQ-24104/approve").header(ACTOR, "S01")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING_APPROVER"));
        mvc.perform(post("/quotes/DQ-24104/reject").header(ACTOR, "U05")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));
        mvc.perform(get("/quotes/DQ-24104/audit").header(ACTOR, "S02")).andExpect(status().isOk())
                .andExpect(jsonPath("$[3].action").value("REJECT"))
                .andExpect(jsonPath("$[3].actorId").value("U05"))
                .andExpect(jsonPath("$[3].afterStatus").value("REJECTED"));
    }

    @Test
    void serializesConcurrentDecisionsOnTheSameQuote() throws Exception {
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var approval = workers.submit(() -> mvc.perform(post("/quotes/DQ-24108/approve").header(ACTOR, "S01"))
                    .andReturn().getResponse().getStatus());
            var rejection = workers.submit(() -> mvc.perform(post("/quotes/DQ-24108/reject").header(ACTOR, "S02"))
                    .andReturn().getResponse().getStatus());
            assertThat(List.of(approval.get(), rejection.get())).containsExactlyInAnyOrder(200, 409);
        }
        mvc.perform(get("/quotes/DQ-24108/audit").header(ACTOR, "S03")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3));
    }
}
