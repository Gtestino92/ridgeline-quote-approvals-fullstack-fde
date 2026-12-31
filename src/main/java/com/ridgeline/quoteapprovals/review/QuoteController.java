package com.ridgeline.quoteapprovals.review;

import com.ridgeline.quoteapprovals.persistence.WorkflowStatus;
import com.ridgeline.quoteapprovals.reporting.ReportingSnapshot;
import com.ridgeline.quoteapprovals.reporting.ReportingSnapshot.Approver;
import com.ridgeline.quoteapprovals.review.QuoteReview.AuditView;
import com.ridgeline.quoteapprovals.review.QuoteReview.Decision;
import com.ridgeline.quoteapprovals.review.QuoteReview.QuoteView;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/quotes")
class QuoteController {
    private static final String USER_HEADER = "X-User-Id";
    private final ReportingSnapshot reporting;
    private final QuoteReview review;

    QuoteController(ReportingSnapshot reporting, QuoteReview review) {
        this.reporting = reporting;
        this.review = review;
    }

    @GetMapping
    List<QuoteView> list(@RequestHeader(value = USER_HEADER, required = false) String userId,
                        @RequestParam(required = false) WorkflowStatus status) {
        return review.list(actor(userId), status);
    }

    @GetMapping("/{draftId}")
    QuoteView get(@RequestHeader(value = USER_HEADER, required = false) String userId, @PathVariable String draftId) {
        return review.get(actor(userId), draftId);
    }

    @GetMapping("/{draftId}/audit")
    List<AuditView> audit(@RequestHeader(value = USER_HEADER, required = false) String userId,
                          @PathVariable String draftId) {
        return review.history(actor(userId), draftId);
    }

    @PostMapping("/{draftId}/approve")
    QuoteView approve(@RequestHeader(value = USER_HEADER, required = false) String userId, @PathVariable String draftId) {
        return review.decide(actor(userId), draftId, Decision.APPROVE);
    }

    @PostMapping("/{draftId}/reject")
    QuoteView reject(@RequestHeader(value = USER_HEADER, required = false) String userId, @PathVariable String draftId) {
        return review.decide(actor(userId), draftId, Decision.REJECT);
    }

    private Approver actor(String userId) {
        Approver approver = userId == null ? null : reporting.approvers().get(userId);
        if (approver == null) {
            throw new UnknownActor();
        }
        return approver;
    }

    @ExceptionHandler(UnknownActor.class)
    ProblemDetail unauthorized() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, "Provide a known X-User-Id");
    }

    @ExceptionHandler(QuoteReview.QuoteForbidden.class)
    ProblemDetail forbidden() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, "Actor cannot perform this action on this quote");
    }

    @ExceptionHandler(QuoteReview.QuoteNotFound.class)
    ProblemDetail missing(QuoteReview.QuoteNotFound exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, exception.getMessage());
    }

    @ExceptionHandler(QuoteReview.TerminalQuote.class)
    ProblemDetail conflict(QuoteReview.TerminalQuote exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, exception.getMessage());
    }

    private static class UnknownActor extends RuntimeException {
    }
}
