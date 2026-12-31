package com.ridgeline.quoteapprovals.draft;

import com.ridgeline.quoteapprovals.config.ApprovalPolicy;
import com.ridgeline.quoteapprovals.pricing.QuotePricing;
import com.ridgeline.quoteapprovals.reporting.ReportingSnapshot;
import com.ridgeline.quoteapprovals.routing.ApprovalRouting;
import com.ridgeline.quoteapprovals.stock.StockChecks;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

@Service
public class QuoteProcessing {
    private final Clock clock;
    private final QuotePricing pricing;
    private final StockChecks stock;
    private final ApprovalRouting routing;

    public QuoteProcessing(@Qualifier("businessClock") Clock clock, QuotePricing pricing, StockChecks stock,
                           ApprovalRouting routing) {
        this.clock = clock;
        this.pricing = pricing;
        this.stock = stock;
        this.routing = routing;
    }

    public Result process(DraftLoader.ValidDraft validated, ReportingSnapshot snapshot, ApprovalPolicy policy) {
        var referenceTime = OffsetDateTime.now(clock);
        var draft = validated.draft();
        var price = pricing.calculate(draft, snapshot, policy, referenceTime);
        String region = snapshot.customers().get(draft.customerId()).region();
        var decision = routing.route(price, region, snapshot, policy, referenceTime.toLocalDate());
        var flags = new ArrayList<>(validated.flags());
        flags.addAll(price.flags());
        flags.addAll(stock.check(draft.lines(), referenceTime, policy.stockMaxAge()));
        return new Result(draft.id(), price, decision, List.copyOf(flags));
    }

    public record Result(String draftId, QuotePricing.Result pricing, ApprovalRouting.Decision routing,
                         List<ReviewFlag> flags) {
    }
}
