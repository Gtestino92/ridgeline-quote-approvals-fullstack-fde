package com.ridgeline.quoteapprovals.draft;

import com.ridgeline.quoteapprovals.config.ApprovalPolicy;
import com.ridgeline.quoteapprovals.reporting.ReportingSnapshot;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

@Component
public class DraftLoader {
    private final JsonMapper json = JsonMapper.builder()
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .disable(DateTimeFeature.ADJUST_DATES_TO_CONTEXT_TIME_ZONE)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    public List<Result> load(Path path, ReportingSnapshot reporting, ApprovalPolicy policy) {
        JsonNode root;
        try {
            root = json.readTree(path.toFile());
        } catch (JacksonException ex) {
            throw new IllegalStateException("Cannot read draft input " + path, ex);
        }
        if (root == null || !root.path("drafts").isArray()) {
            throw new IllegalStateException(path + " must contain a drafts array");
        }
        JsonNode drafts = root.path("drafts");

        List<Result> results = new ArrayList<>();
        for (int index = 0; index < drafts.size(); index++) {
            JsonNode raw = drafts.get(index);
            try {
                if (!raw.isObject()) {
                    throw new IllegalArgumentException("draft must be an object");
                }
                DraftQuote draft = json.treeToValue(raw, DraftQuote.class);
                results.add(new ValidDraft(draft, validate(draft, reporting, policy.lowConfidenceThreshold())));
            } catch (JacksonException | IllegalArgumentException ex) {
                String error = ex instanceof JacksonException jackson ? jackson.getOriginalMessage() : ex.getMessage();
                results.add(new InvalidDraft(index + 1, raw.path("draft_id").stringValueOpt().orElse(null), error));
            }
        }
        return List.copyOf(results);
    }

    private static List<ReviewFlag> validate(DraftQuote draft, ReportingSnapshot reporting, BigDecimal threshold) {
        requireText(draft.id(), "draft_id");
        requireText(draft.rfqId(), "rfq_id");
        requireText(draft.customerId(), "customer_id");
        requireText(draft.preparedBy(), "prepared_by");
        if (draft.createdAt() == null) {
            throw new IllegalArgumentException("created_at is required");
        }
        requireRange(draft.proposedDiscountPct(), BigDecimal.valueOf(100), "proposed_discount_pct");
        if (!reporting.customers().containsKey(draft.customerId())) {
            throw new IllegalArgumentException("Unknown customer_id " + draft.customerId());
        }
        if (draft.lines() == null || draft.lines().isEmpty()) {
            throw new IllegalArgumentException("At least one line is required");
        }

        List<ReviewFlag> flags = new ArrayList<>();
        var seen = new HashSet<Integer>();
        for (DraftQuote.Line line : draft.lines()) {
            if (line == null || line.number() == null || line.number() <= 0 || !seen.add(line.number())) {
                throw new IllegalArgumentException("Line identifiers must be positive and unique");
            }
            String location = "line " + line.number();
            requireText(line.partNumber(), location + " part_number");
            requireText(line.unit(), location + " unit");
            if (line.description() == null) {
                throw new IllegalArgumentException(location + " description is required");
            }
            if (line.quantity() == null || line.quantity().signum() <= 0) {
                throw new IllegalArgumentException(location + " quantity must be positive");
            }
            requireRange(line.extractionConfidence(), BigDecimal.ONE, location + " extraction_confidence");
            if (!reporting.products().containsKey(line.partNumber())) {
                throw new IllegalArgumentException(location + " has unknown part_number " + line.partNumber());
            }
            if (line.extractionConfidence().compareTo(threshold) < 0) {
                flags.add(new ReviewFlag(ReviewFlag.Type.LOW_EXTRACTION_CONFIDENCE, line.number(),
                        "extraction confidence " + line.extractionConfidence().toPlainString()));
            }
        }
        return List.copyOf(flags);
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
    }

    private static void requireRange(BigDecimal value, BigDecimal max, String field) {
        if (value == null || value.signum() < 0 || value.compareTo(max) > 0) {
            throw new IllegalArgumentException(field + " must be between 0 and " + max);
        }
    }

    public sealed interface Result permits ValidDraft, InvalidDraft {
    }

    public record ValidDraft(DraftQuote draft, List<ReviewFlag> flags) implements Result {
    }

    public record InvalidDraft(int inputPosition, String draftId, String reason) implements Result {
    }
}
