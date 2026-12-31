package com.ridgeline.quoteapprovals.draft;

import com.ridgeline.quoteapprovals.config.ApprovalPolicy;
import com.ridgeline.quoteapprovals.persistence.DraftAuditEvent;
import com.ridgeline.quoteapprovals.persistence.DraftAuditEvent.Action;
import com.ridgeline.quoteapprovals.persistence.DraftAuditRepository;
import com.ridgeline.quoteapprovals.persistence.DraftReceipt;
import com.ridgeline.quoteapprovals.persistence.DraftReceiptRepository;
import com.ridgeline.quoteapprovals.persistence.WorkflowStatus;
import com.ridgeline.quoteapprovals.pricing.QuotePricing;
import com.ridgeline.quoteapprovals.reporting.ReportingSnapshot;
import com.ridgeline.quoteapprovals.routing.ApprovalRouting;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.Optional;

@Service
class DraftIntake {
    private static final Logger log = LoggerFactory.getLogger(DraftIntake.class);
    private final DraftReceiptRepository receipts;
    private final DraftAuditRepository audit;
    private final QuoteProcessing processing;
    private final JsonMapper json;
    private final Clock clock;

    DraftIntake(DraftReceiptRepository receipts, DraftAuditRepository audit, QuoteProcessing processing,
                JsonMapper json, @Qualifier("executionClock") Clock clock) {
        this.receipts = receipts;
        this.audit = audit;
        this.processing = processing;
        this.json = json;
        this.clock = clock;
    }

    @Transactional
    public Optional<String> accept(DraftLoader.Result input, ReportingSnapshot snapshot, ApprovalPolicy policy) {
        Instant receivedAt = clock.instant();
        String draftId = switch (input) {
            case DraftLoader.ValidDraft valid -> valid.draft().id();
            case DraftLoader.InvalidDraft invalid -> invalid.draftId();
        };
        if (draftId != null && receipts.findByDraftId(draftId).isPresent()) {
            log.info("Draft {} reused its persisted initial routing result", draftId);
            return Optional.of(draftId);
        }
        if (input instanceof DraftLoader.InvalidDraft invalid) {
            String detail = "Input position " + invalid.inputPosition() + ": " + invalid.reason();
            record(draftId, Action.VALIDATION_FAILED, receivedAt, null, detail);
            log.warn("Draft {} failed validation: {}", draftId, detail);
            return Optional.empty();
        }

        var valid = (DraftLoader.ValidDraft) input;
        var draft = valid.draft();
        var sourceTime = draft.createdAt().toInstant();
        String canonicalLines = canonicalLines(draft);
        var match = receipts.findByRfqIdAndSourceReceivedAtBetweenOrderBySourceReceivedAtDescIdDesc(
                        draft.rfqId(), sourceTime.minus(policy.duplicateWindow()), sourceTime).stream()
                .filter(prior -> prior.canonicalLines().equals(canonicalLines))
                .findFirst();
        record(draftId, Action.RECEIVED, receivedAt, null, "Source receipt time " + sourceTime);
        if (match.isPresent()) {
            var prior = match.get();
            String original = prior.duplicateOf() == null ? prior.draftId() : prior.duplicateOf();
            receipts.save(new DraftReceipt(draftId, draft.rfqId(), sourceTime, receivedAt, canonicalLines,
                    json.writeValueAsString(draft), null, original));
            record(draftId, Action.DUPLICATE_DETECTED, clock.instant(), null,
                    "Matched draft " + prior.draftId() + "; original draft " + original);
            log.info("Draft {} is a duplicate of {}", draftId, original);
            return Optional.of(draftId);
        }

        QuoteProcessing.Result result;
        try {
            result = processing.process(valid, snapshot, policy);
        } catch (QuotePricing.UnpriceableQuote | ApprovalRouting.UnresolvedRouting ex) {
            record(draftId, Action.PROCESSING_FAILED, clock.instant(), null, ex.getMessage());
            log.warn("Draft {} could not be processed: {}", draftId, ex.getMessage());
            return Optional.empty();
        }
        var receipt = receipts.save(new DraftReceipt(draftId, draft.rfqId(), sourceTime, receivedAt, canonicalLines,
                json.writeValueAsString(draft), json.writeValueAsString(result), null));
        record(draftId, Action.ROUTED, clock.instant(), receipt.workflowStatus(),
                json.writeValueAsString(result.routing()));
        log.info("Draft {} net={} effective_discount_pct={} tier={} approver={} flags={}",
                draftId, result.pricing().netTotal(), result.pricing().effectiveDiscountPct(),
                result.routing().tier(), result.routing().assignedApproverId(), result.flags());
        return Optional.of(draftId);
    }

    private String canonicalLines(DraftQuote draft) {
        var lines = draft.lines().stream()
                .sorted(Comparator.comparing(DraftQuote.Line::number))
                .map(line -> new DraftQuote.Line(line.number(), line.partNumber(), line.description(),
                        line.quantity().stripTrailingZeros(), line.unit(), line.extractionConfidence().stripTrailingZeros()))
                .toList();
        return json.writeValueAsString(lines);
    }

    private void record(String draftId, Action action, Instant timestamp, WorkflowStatus after, String detail) {
        audit.save(new DraftAuditEvent(draftId, "system", action, timestamp, null, after, detail));
    }
}
