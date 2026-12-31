package com.ridgeline.quoteapprovals.reporting;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

public record ReportingSnapshot(
        Map<String, Product> products,
        Map<String, Customer> customers,
        Map<ContractKey, List<ContractPrice>> contractPrices,
        Map<String, Approver> approvers,
        OffsetDateTime exportedAt
) {
    public record Product(String partNumber, String description, String category, String unit, BigDecimal listPrice,
                          String status, String replacedBy, String primaryWarehouse) {
    }

    public record Customer(String id, String name, String region, String pricingTier) {
    }

    public record ContractKey(String customerId, String partNumber) {
    }

    public record ContractPrice(ContractKey key, BigDecimal price, LocalDate validFrom, LocalDate validTo) {
    }

    public record Approver(String id, String name, Role role, String region, String backupId,
                           LocalDate outOfOfficeFrom, LocalDate outOfOfficeTo) {
    }

    public enum Role {
        QUOTE_SPECIALIST, REGIONAL_MANAGER, SALES_OPERATIONS_DIRECTOR, VP_SALES
    }
}
