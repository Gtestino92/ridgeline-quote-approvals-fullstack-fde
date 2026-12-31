package com.ridgeline.quoteapprovals.pricing;

import com.ridgeline.quoteapprovals.config.ApprovalPolicy;
import com.ridgeline.quoteapprovals.draft.DraftQuote;
import com.ridgeline.quoteapprovals.draft.ReviewFlag;
import com.ridgeline.quoteapprovals.reporting.ReportingSnapshot;
import com.ridgeline.quoteapprovals.reporting.ReportingSnapshot.ContractKey;
import com.ridgeline.quoteapprovals.reporting.ReportingSnapshot.ContractPrice;
import com.ridgeline.quoteapprovals.reporting.ReportingSnapshot.Product;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class QuotePricingTest {
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-10-12T09:30:00-05:00");
    private static final ApprovalPolicy POLICY = ApprovalPolicy.load(Path.of("config/approval-policy.yaml"));
    private static final ContractKey KEY = new ContractKey("C1", "P1");
    private final QuotePricing pricing = new QuotePricing();

    @ParameterizedTest
    @ValueSource(strings = {"2026-10-12", "2026-10-13"})
    void appliesContractOnBothInclusiveDatesThenAppliesProposedDiscount(String date) {
        var contract = price("8.337", "2026-10-12", "2026-10-13");
        var result = pricing.calculate(draft(), snapshot("10.00", NOW, contract), POLICY,
                NOW.with(LocalDate.parse(date)));

        assertThat(result.listTotal()).isEqualByComparingTo("15.00");
        assertThat(result.baseTotal()).isEqualByComparingTo("12.5055");
        assertThat(result.netTotal()).isEqualTo(new BigDecimal("11.25"));
        assertThat(result.effectiveDiscountPct()).isEqualTo(new BigDecimal("25.00"));
        assertThat(result.flags()).isEmpty();
    }

    @Test
    void fallsBackToListAndFlagsExpiredContract() {
        var result = pricing.calculate(draft(), snapshot("10", NOW, price("8", "2026-10-01", "2026-10-11")),
                POLICY, NOW);

        assertThat(result.netTotal()).isEqualTo(new BigDecimal("13.50"));
        assertThat(result.flags()).singleElement().satisfies(flag -> {
            assertThat(flag.type()).isEqualTo(ReviewFlag.Type.EXPIRED_CONTRACT);
            assertThat(flag.line()).isEqualTo(1);
        });
    }

    @Test
    void fallsBackToListForFutureContractWithoutFlaggingExpiration() {
        var result = pricing.calculate(draft(), snapshot("10", NOW, price("8", "2026-10-13", "2026-10-22")),
                POLICY, NOW);

        assertThat(result.netTotal()).isEqualTo(new BigDecimal("13.50"));
        assertThat(result.flags()).isEmpty();
    }

    @Test
    void flagsReportingAgeOnlyAfterTheConfiguredLimit() {
        var limit = NOW.minus(POLICY.reportingMaxAge());
        assertThat(pricing.calculate(draft(), snapshot("10", limit), POLICY, NOW).flags()).isEmpty();
        assertThat(pricing.calculate(draft(), snapshot("10", limit.minusNanos(1)), POLICY, NOW).flags())
                .singleElement().satisfies(flag -> {
                    assertThat(flag.type()).isEqualTo(ReviewFlag.Type.STALE_PRICING);
                    assertThat(flag.line()).isNull();
                });
    }

    @Test
    void failsWhenEffectiveDiscountHasNoListTotal() {
        assertThatThrownBy(() -> pricing.calculate(draft(), snapshot("0", NOW), POLICY, NOW))
                .isInstanceOf(QuotePricing.UnpriceableQuote.class)
                .hasMessageContaining("positive list total");
    }

    private static DraftQuote draft() {
        var line = new DraftQuote.Line(1, "P1", "Part", new BigDecimal("1.5"), "EA", BigDecimal.ONE);
        return new DraftQuote("D1", "R1", "C1", NOW, "S1", BigDecimal.TEN, List.of(line), null);
    }

    private static ContractPrice price(String amount, String from, String to) {
        return new ContractPrice(KEY, new BigDecimal(amount), LocalDate.parse(from), LocalDate.parse(to));
    }

    private static ReportingSnapshot snapshot(String listPrice, OffsetDateTime exportedAt, ContractPrice... contracts) {
        var product = new Product("P1", "Part", "Hardware", "EA", new BigDecimal(listPrice), "active", null, "DAL");
        return new ReportingSnapshot(Map.of("P1", product), Map.of(), Map.of(KEY, List.of(contracts)),
                Map.of(), exportedAt);
    }
}
