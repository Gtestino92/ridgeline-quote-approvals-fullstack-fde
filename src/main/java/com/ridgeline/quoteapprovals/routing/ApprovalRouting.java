package com.ridgeline.quoteapprovals.routing;

import com.ridgeline.quoteapprovals.config.ApprovalPolicy;
import com.ridgeline.quoteapprovals.pricing.QuotePricing;
import com.ridgeline.quoteapprovals.reporting.ReportingSnapshot;
import com.ridgeline.quoteapprovals.reporting.ReportingSnapshot.Approver;
import com.ridgeline.quoteapprovals.reporting.ReportingSnapshot.Role;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

@Component
public class ApprovalRouting {
    public Decision route(QuotePricing.Result pricing, String region, ReportingSnapshot reporting,
                          ApprovalPolicy policy, LocalDate date) {
        if (pricing.discountExceeds(policy.managerMaxDiscountPct())) {
            return assign(Tier.VP, Role.VP_SALES, null, reporting, date);
        }
        if (pricing.discountExceeds(policy.specialistMaxDiscountPct())
                || pricing.netTotal().compareTo(policy.managerMinNetTotal()) >= 0) {
            return assign(Tier.REGIONAL_MANAGER, Role.REGIONAL_MANAGER, region, reporting, date);
        }
        return new Decision(Tier.SPECIALIST_ONLY, null, null, "specialist sign-off is sufficient", date);
    }

    private Decision assign(Tier tier, Role role, String region, ReportingSnapshot reporting, LocalDate date) {
        var candidates = reporting.approvers().values().stream()
                .filter(approver -> approver.role() == role && (region == null || region.equals(approver.region())))
                .toList();
        if (candidates.size() != 1) {
            throw new UnresolvedRouting("Expected one " + role + " for "
                    + (region == null ? "all regions" : region) + "; found " + candidates.size());
        }
        Approver primary = candidates.getFirst();
        if (!absentOn(primary, date)) {
            return new Decision(tier, primary.id(), primary.id(), "primary approver available", date);
        }

        Approver backup = primary.backupId() == null ? null : reporting.approvers().get(primary.backupId());
        if (backup == null || absentOn(backup, date)) {
            throw new UnresolvedRouting("No available direct backup for " + primary.id());
        }
        return new Decision(tier, primary.id(), backup.id(), "primary approver out of office", date);
    }

    private boolean absentOn(Approver approver, LocalDate date) {
        return approver.outOfOfficeFrom() != null && !date.isBefore(approver.outOfOfficeFrom())
                && !date.isAfter(approver.outOfOfficeTo());
    }

    public enum Tier {
        SPECIALIST_ONLY, REGIONAL_MANAGER, VP
    }

    public record Decision(Tier tier, String primaryApproverId, String assignedApproverId,
                           String assignmentReason, LocalDate decisionDate) {
    }

    public static class UnresolvedRouting extends RuntimeException {
        public UnresolvedRouting(String message) {
            super(message);
        }
    }
}
