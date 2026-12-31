package com.ridgeline.quoteapprovals.review;

import com.ridgeline.quoteapprovals.draft.DraftQuote;
import com.ridgeline.quoteapprovals.draft.QuoteProcessing;
import com.ridgeline.quoteapprovals.draft.ReviewFlag;
import com.ridgeline.quoteapprovals.persistence.DraftAuditEvent;
import com.ridgeline.quoteapprovals.persistence.DraftAuditRepository;
import com.ridgeline.quoteapprovals.persistence.DraftReceipt;
import com.ridgeline.quoteapprovals.persistence.DraftReceiptRepository;
import com.ridgeline.quoteapprovals.persistence.WorkflowStatus;
import com.ridgeline.quoteapprovals.pricing.QuotePricing;
import com.ridgeline.quoteapprovals.reporting.ReportingSnapshot.Approver;
import com.ridgeline.quoteapprovals.reporting.ReportingSnapshot.Role;
import com.ridgeline.quoteapprovals.routing.ApprovalRouting.Tier;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;

@Service
@Transactional(readOnly = true)
class QuoteReview {
    private final DraftReceiptRepository receipts;
    private final DraftAuditRepository audit;
    private final JsonMapper json;
    private final Clock clock;

    QuoteReview(DraftReceiptRepository receipts, DraftAuditRepository audit, JsonMapper json,
                @Qualifier("executionClock") Clock clock) {
        this.receipts = receipts;
        this.audit = audit;
        this.json = json;
        this.clock = clock;
    }

    public List<QuoteView> list(Approver actor, WorkflowStatus status) {
        return receipts.findReviewable(status).stream().map(this::load)
                .filter(quote -> canView(actor, quote))
                .map(this::view).toList();
    }

    public QuoteView get(Approver actor, String draftId) {
        return view(visibleQuote(actor, draftId));
    }

    public List<AuditView> history(Approver actor, String draftId) {
        visibleQuote(actor, draftId);
        return audit.findByDraftIdOrderByIdAsc(draftId).stream()
                .map(event -> new AuditView(event.actorId(), event.action(), event.occurredAt(),
                        event.beforeStatus(), event.afterStatus(), event.detail()))
                .toList();
    }

    @Transactional
    public QuoteView decide(Approver actor, String draftId, Decision decision) {
        var receipt = receipts.lockReviewable(draftId).orElseThrow(() -> new QuoteNotFound(draftId));
        var quote = load(receipt);
        requireVisible(actor, quote);
        WorkflowStatus before = receipt.workflowStatus();
        switch (before) {
            case APPROVED, REJECTED -> throw new TerminalQuote(draftId);
            case PENDING_SPECIALIST -> {
                if (actor.role() != Role.QUOTE_SPECIALIST) {
                    throw new QuoteForbidden();
                }
            }
            case PENDING_APPROVER -> {
                if (!actor.id().equals(quote.initial().routing().assignedApproverId())) {
                    throw new QuoteForbidden();
                }
            }
        }

        WorkflowStatus after;
        if (decision == Decision.REJECT) {
            after = WorkflowStatus.REJECTED;
        } else if (before == WorkflowStatus.PENDING_SPECIALIST && quote.initial().routing().tier() != Tier.SPECIALIST_ONLY) {
            after = WorkflowStatus.PENDING_APPROVER;
        } else {
            after = WorkflowStatus.APPROVED;
        }
        receipt.transitionTo(after);
        audit.save(new DraftAuditEvent(draftId, actor.id(), decision.action, clock.instant(), before, after,
                "Decision at " + before.name()));
        return view(quote);
    }

    private StoredQuote visibleQuote(Approver actor, String draftId) {
        var receipt = receipts.findByDraftIdAndWorkflowStatusIsNotNull(draftId)
                .orElseThrow(() -> new QuoteNotFound(draftId));
        var quote = load(receipt);
        requireVisible(actor, quote);
        return quote;
    }

    private static void requireVisible(Approver actor, StoredQuote quote) {
        if (!canView(actor, quote)) {
            throw new QuoteForbidden();
        }
    }

    private static boolean canView(Approver actor, StoredQuote quote) {
        return actor.role() == Role.QUOTE_SPECIALIST || actor.id().equals(quote.initial().routing().assignedApproverId());
    }

    private StoredQuote load(DraftReceipt receipt) {
        return new StoredQuote(receipt, json.readValue(receipt.initialResultJson(), QuoteProcessing.Result.class));
    }

    private QuoteView view(StoredQuote quote) {
        var draft = json.readValue(quote.receipt().draftJson(), DraftQuote.class);
        var routing = quote.initial().routing();
        var pricing = quote.initial().pricing();
        return new QuoteView(draft.id(), draft.rfqId(), draft.customerId(), quote.receipt().workflowStatus(),
                routing.tier(), routing.assignedApproverId(), pricing.listTotal(), pricing.baseTotal(),
                pricing.netTotal(), pricing.effectiveDiscountPct(), quote.initial().flags(), draft.lines(), pricing.lines());
    }

    private record StoredQuote(DraftReceipt receipt, QuoteProcessing.Result initial) {
    }

    enum Decision {
        APPROVE(DraftAuditEvent.Action.APPROVE), REJECT(DraftAuditEvent.Action.REJECT);

        private final DraftAuditEvent.Action action;

        Decision(DraftAuditEvent.Action action) {
            this.action = action;
        }
    }

    record QuoteView(String draftId, String rfqId, String customerId, WorkflowStatus status, Tier tier, String approverId,
                     BigDecimal listTotal, BigDecimal baseTotal, BigDecimal netTotal, BigDecimal effectiveDiscountPct,
                     List<ReviewFlag> specialistReviewFlags, List<DraftQuote.Line> lines, List<QuotePricing.PricedLine> pricedLines) {
    }

    record AuditView(String actorId, DraftAuditEvent.Action action, Instant occurredAt, WorkflowStatus beforeStatus,
                     WorkflowStatus afterStatus, String detail) {
    }

    static class QuoteNotFound extends RuntimeException {
        QuoteNotFound(String draftId) {
            super("No reviewable quote " + draftId);
        }
    }

    static class QuoteForbidden extends RuntimeException {
    }

    static class TerminalQuote extends RuntimeException {
        TerminalQuote(String draftId) {
            super("Quote " + draftId + " already has a final decision");
        }
    }
}
