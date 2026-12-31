package com.ridgeline.quoteapprovals.draft;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.ridgeline.quoteapprovals.persistence.DraftReceipt;
import com.ridgeline.quoteapprovals.persistence.DraftReceiptRepository;
import com.ridgeline.quoteapprovals.routing.ApprovalRouting;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
class RoutingOutput {
    private final DraftReceiptRepository receipts;
    private final JsonMapper json;

    RoutingOutput(DraftReceiptRepository receipts, JsonMapper json) {
        this.receipts = receipts;
        this.json = json;
    }

    void write(Path path, List<String> draftIds) throws IOException {
        var stored = receipts.findAllByDraftIdIn(draftIds).stream()
                .collect(Collectors.toMap(DraftReceipt::draftId, Function.identity()));
        List<Row> rows = draftIds.stream().map(id -> row(stored.get(id))).toList();
        Path target = path.toAbsolutePath();
        Path directory = Files.createDirectories(target.getParent());
        Path staged = Files.createTempFile(directory, ".routing-results-", ".tmp");
        try {
            Files.writeString(staged, json.writerWithDefaultPrettyPrinter().writeValueAsString(rows) + "\n");
            try {
                Files.move(staged, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(staged, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    private Row row(DraftReceipt receipt) {
        if (receipt.duplicateOf() != null) {
            return new Row(receipt.draftId(), "duplicate", null, null, null, List.of(), receipt.duplicateOf());
        }
        var result = json.readValue(receipt.initialResultJson(), QuoteProcessing.Result.class);
        String status = result.routing().tier() == ApprovalRouting.Tier.SPECIALIST_ONLY
                ? "specialist_only" : "approver_required";
        var flags = result.flags().stream().map(flag -> new Flag(flag.line(), flag.reason())).toList();
        return new Row(receipt.draftId(), status, result.pricing().netTotal(), result.pricing().effectiveDiscountPct(),
                result.routing().assignedApproverId(), flags, null);
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    @JsonPropertyOrder({"draft_id", "status", "net_total", "effective_discount_pct", "approver_id",
            "specialist_review_flags", "duplicate_of"})
    private record Row(@JsonProperty("draft_id") String draftId, String status,
                       @JsonProperty("net_total") BigDecimal netTotal,
                       @JsonProperty("effective_discount_pct") BigDecimal effectiveDiscountPct,
                       @JsonProperty("approver_id") String approverId,
                       @JsonProperty("specialist_review_flags") List<Flag> flags,
                       @JsonProperty("duplicate_of") String duplicateOf) {
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    private record Flag(Integer line, String reason) {
    }
}
