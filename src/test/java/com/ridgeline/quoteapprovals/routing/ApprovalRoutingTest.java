package com.ridgeline.quoteapprovals.routing;

import com.ridgeline.quoteapprovals.config.ApprovalPolicy;
import com.ridgeline.quoteapprovals.pricing.QuotePricing;
import com.ridgeline.quoteapprovals.reporting.ReportingSnapshot;
import com.ridgeline.quoteapprovals.reporting.ReportingSnapshot.Approver;
import com.ridgeline.quoteapprovals.reporting.ReportingSnapshot.Role;
import com.ridgeline.quoteapprovals.routing.ApprovalRouting.Tier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ApprovalRoutingTest {
    private static final ApprovalPolicy POLICY = ApprovalPolicy.load(Path.of("config/approval-policy.yaml"));
    private static final LocalDate DATE = LocalDate.parse("2026-10-12");
    private static final Approver MANAGER = new Approver("M1", "Manager", Role.REGIONAL_MANAGER, "West", "B1", null, null);
    private static final Approver VP = new Approver("V1", "VP", Role.VP_SALES, "ALL", null, null, null);
    private final ApprovalRouting routing = new ApprovalRouting();

    @ParameterizedTest
    @CsvSource({
            "10000, 8500.00, 15.00, SPECIALIST_ONLY",
            "10000, 8499.99, 15.00, REGIONAL_MANAGER",
            "10000, 7500.00, 25.00, REGIONAL_MANAGER",
            "10000, 7499.99, 25.00, VP",
            "24999.99, 24999.99, 0.00, SPECIALIST_ONLY",
            "25000, 25000.00, 0.00, REGIONAL_MANAGER",
            "50000, 35000.00, 30.00, VP"
    })
    void appliesExactThresholdsAndVpPrecedence(String list, String net, String display, Tier expected) {
        var pricing = price(list, net);
        var result = routing.route(pricing, "West", snapshot(MANAGER, VP), POLICY, DATE);

        assertThat(pricing.effectiveDiscountPct()).isEqualTo(new BigDecimal(display));
        assertThat(result.tier()).isEqualTo(expected);
        switch (expected) {
            case SPECIALIST_ONLY -> assertThat(result.assignedApproverId()).isNull();
            case REGIONAL_MANAGER -> assertThat(result.assignedApproverId()).isEqualTo("M1");
            case VP -> assertThat(result.assignedApproverId()).isEqualTo("V1");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-10-12", "2026-10-16"})
    void assignsDirectBackupWithDifferentRoleOnBothOutOfOfficeBoundaries(String date) {
        var absent = new Approver("M1", "Manager", Role.REGIONAL_MANAGER, "West", "B1", DATE, DATE.plusDays(4));
        var backup = new Approver("B1", "Backup", Role.SALES_OPERATIONS_DIRECTOR, "ALL", null, null, null);
        var result = routing.route(price("100", "80"), "West", snapshot(absent, backup), POLICY, LocalDate.parse(date));

        assertThat(result.primaryApproverId()).isEqualTo("M1");
        assertThat(result.assignedApproverId()).isEqualTo("B1");
        assertThat(result.assignmentReason()).contains("out of office");
        assertThat(result.tier()).isEqualTo(Tier.REGIONAL_MANAGER);
    }

    @Test
    void reportsUnresolvedRoutingWhenTheDirectBackupIsAlsoAbsent() {
        var absent = new Approver("M1", "Manager", Role.REGIONAL_MANAGER, "West", "B1", DATE, DATE);
        var backup = new Approver("B1", "Backup", Role.SALES_OPERATIONS_DIRECTOR, "ALL", "V1", DATE, DATE);

        assertThatThrownBy(() -> routing.route(price("100", "80"), "West", snapshot(absent, backup, VP), POLICY, DATE))
                .isInstanceOf(ApprovalRouting.UnresolvedRouting.class)
                .hasMessageContaining("No available direct backup for M1");
        assertThatThrownBy(() -> routing.route(price("100", "80"), "West", snapshot(VP), POLICY, DATE))
                .isInstanceOf(ApprovalRouting.UnresolvedRouting.class)
                .hasMessageContaining("REGIONAL_MANAGER for West");
    }

    private static QuotePricing.Result price(String list, String net) {
        return new QuotePricing.Result(new BigDecimal(list), new BigDecimal(list), new BigDecimal(net),
                List.of(), List.of());
    }

    private static ReportingSnapshot snapshot(Approver... approvers) {
        Map<String, Approver> byId = new HashMap<>();
        for (Approver approver : approvers) {
            byId.put(approver.id(), approver);
        }
        return new ReportingSnapshot(Map.of(), Map.of(), Map.of(), byId, null);
    }
}
