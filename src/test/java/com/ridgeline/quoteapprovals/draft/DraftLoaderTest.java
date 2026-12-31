package com.ridgeline.quoteapprovals.draft;

import com.ridgeline.quoteapprovals.config.ApprovalPolicy;
import com.ridgeline.quoteapprovals.reporting.ReportingLoader;
import com.ridgeline.quoteapprovals.reporting.ReportingSnapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DraftLoaderTest {
    private static final String LINE = """
            {"line":1,"part_number":"RL183810","description":"Bearing, sealed",
             "quantity":2.000000000000000001,"unit":"EA","extraction_confidence":0.85}
            """;
    private static final String DRAFT = """
            {"draft_id":"DQ-1","rfq_id":"RFQ-1","customer_id":"C1001","prepared_by":"S01",
             "created_at":"2026-10-12T09:00:00-05:00","proposed_discount_pct":0,"lines":[%s]}
            """;
    private static final ReportingSnapshot REPORTING =
            new ReportingLoader(JsonMapper.builder().build()).load(Path.of("data-pack/reporting_db"));
    private static final ApprovalPolicy POLICY = ApprovalPolicy.load(Path.of("config/approval-policy.yaml"));

    private final DraftLoader loader = new DraftLoader();

    @TempDir
    Path temporary;

    @Test
    void loadsAllTenOriginalDraftsAndFlagsOnlyLowConfidence() {
        var results = loader.load(Path.of("data-pack/draft_quotes.json"), REPORTING, POLICY);

        assertThat(results).hasSize(10).allSatisfy(result -> assertThat(result).isInstanceOf(DraftLoader.ValidDraft.class));
        assertThat(results.stream().map(DraftLoader.ValidDraft.class::cast).flatMap(result -> result.flags().stream()))
                .extracting(ReviewFlag::reason)
                .containsExactly("extraction confidence 0.62", "extraction confidence 0.79");
    }

    @Test
    void keepsExactDecimalsAndFlagsOnlyValuesStrictlyBelowThreshold() throws IOException {
        String lower = LINE.replace("0.85", "0.849999999999999999").replace("\"line\":1", "\"line\":2");
        var result = (DraftLoader.ValidDraft) load(DRAFT.formatted(LINE + "," + lower)).getFirst();

        assertThat(result.draft().lines().getFirst().quantity()).isEqualByComparingTo("2.000000000000000001");
        assertThat(result.flags()).containsExactly(new ReviewFlag(ReviewFlag.Type.LOW_EXTRACTION_CONFIDENCE, 2,
                "extraction confidence 0.849999999999999999"));
    }

    @ParameterizedTest
    @CsvSource({
            "C1001, UNKNOWN, Unknown customer_id",
            "RL183810, UNKNOWN, unknown part_number",
            "2.000000000000000001, 0, quantity must be positive",
            "'\"line\":1', '\"line\":0', Line identifiers must be positive and unique",
            "0.85, 1.01, extraction_confidence must be between",
            "'\"proposed_discount_pct\":0', '\"proposed_discount_pct\":101', proposed_discount_pct must be between"
    })
    void recordsInvalidDraftAndContinuesToTheNext(String original, String replacement, String reason)
            throws IOException {
        String valid = DRAFT.formatted(LINE);
        var results = load(valid.replace(original, replacement), valid);

        assertThat(results.getFirst()).isInstanceOfSatisfying(DraftLoader.InvalidDraft.class, invalid -> {
            assertThat(invalid.inputPosition()).isEqualTo(1);
            assertThat(invalid.draftId()).isEqualTo("DQ-1");
            assertThat(invalid.reason()).contains(reason);
        });
        assertThat(results.getLast()).isInstanceOf(DraftLoader.ValidDraft.class);
    }

    @Test
    void rejectsRepeatedLineIdentifiersWithinADraft() throws IOException {
        var result = (DraftLoader.InvalidDraft) load(DRAFT.formatted(LINE + "," + LINE)).getFirst();

        assertThat(result.reason()).contains("positive and unique");
    }

    @Test
    void rejectsAMissingDraftArray() throws IOException {
        Path path = temporary.resolve("invalid.json");
        Files.writeString(path, "{}");

        assertThatThrownBy(() -> loader.load(path, REPORTING, POLICY))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("must contain a drafts array");
    }

    private List<DraftLoader.Result> load(String... drafts) throws IOException {
        Path path = temporary.resolve("drafts.json");
        Files.writeString(path, "{\"drafts\":[" + String.join(",", drafts) + "]}");
        return loader.load(path, REPORTING, POLICY);
    }
}
