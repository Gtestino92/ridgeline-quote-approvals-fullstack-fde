package com.ridgeline.quoteapprovals.pricing;

import com.ridgeline.quoteapprovals.config.ApprovalPolicy;
import com.ridgeline.quoteapprovals.draft.DraftQuote;
import com.ridgeline.quoteapprovals.draft.ReviewFlag;
import com.ridgeline.quoteapprovals.reporting.ReportingSnapshot;
import com.ridgeline.quoteapprovals.reporting.ReportingSnapshot.ContractKey;
import com.ridgeline.quoteapprovals.reporting.ReportingSnapshot.ContractPrice;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

@Component
public class QuotePricing {
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    public Result calculate(DraftQuote draft, ReportingSnapshot reporting, ApprovalPolicy policy,
                            OffsetDateTime referenceTime) {
        var date = referenceTime.toLocalDate();
        var flags = new ArrayList<ReviewFlag>();
        if (Duration.between(reporting.exportedAt(), referenceTime).compareTo(policy.reportingMaxAge()) > 0) {
            flags.add(new ReviewFlag(ReviewFlag.Type.STALE_PRICING, null,
                    "reporting snapshot exported at " + reporting.exportedAt()));
        }

        var pricedLines = new ArrayList<PricedLine>();
        BigDecimal listTotal = BigDecimal.ZERO;
        BigDecimal baseTotal = BigDecimal.ZERO;
        for (DraftQuote.Line line : draft.lines()) {
            var product = reporting.products().get(line.partNumber());
            if (product == null || product.listPrice() == null) {
                throw new UnpriceableQuote("No list price for " + line.partNumber());
            }
            var key = new ContractKey(draft.customerId(), line.partNumber());
            var periods = reporting.contractPrices().getOrDefault(key, List.of());
            ContractPrice active = periods.stream()
                    .filter(period -> !date.isBefore(period.validFrom()) && !date.isAfter(period.validTo()))
                    .findFirst().orElse(null);
            BigDecimal listPrice = product.listPrice();
            BigDecimal unitPrice = listPrice;
            if (active != null) {
                unitPrice = active.price();
            } else if (periods.stream().anyMatch(period -> date.isAfter(period.validTo()))) {
                flags.add(new ReviewFlag(ReviewFlag.Type.EXPIRED_CONTRACT, line.number(),
                        "contract price expired for " + line.partNumber() + "; list price applied"));
            }
            listTotal = listTotal.add(line.quantity().multiply(listPrice));
            baseTotal = baseTotal.add(line.quantity().multiply(unitPrice));
            pricedLines.add(new PricedLine(line.number(), listPrice, unitPrice, active != null));
        }
        if (listTotal.signum() <= 0) {
            throw new UnpriceableQuote("Effective discount requires a positive list total");
        }
        BigDecimal discountFactor = BigDecimal.ONE.subtract(draft.proposedDiscountPct().movePointLeft(2));
        BigDecimal netTotal = baseTotal.multiply(discountFactor).setScale(2, RoundingMode.DOWN);
        return new Result(listTotal, baseTotal, netTotal, List.copyOf(pricedLines), List.copyOf(flags));
    }

    public record PricedLine(int line, BigDecimal listUnitPrice, BigDecimal baseUnitPrice, boolean contractApplied) {
    }

    public record Result(BigDecimal listTotal, BigDecimal baseTotal, BigDecimal netTotal,
                         List<PricedLine> lines, List<ReviewFlag> flags) {
        public BigDecimal effectiveDiscountPct() {
            return discountNumerator().divide(listTotal, 2, RoundingMode.HALF_UP);
        }

        public boolean discountExceeds(BigDecimal thresholdPct) {
            return discountNumerator().compareTo(thresholdPct.multiply(listTotal)) > 0;
        }

        private BigDecimal discountNumerator() {
            return listTotal.subtract(netTotal).multiply(HUNDRED);
        }
    }

    public static class UnpriceableQuote extends RuntimeException {
        public UnpriceableQuote(String message) {
            super(message);
        }
    }
}
