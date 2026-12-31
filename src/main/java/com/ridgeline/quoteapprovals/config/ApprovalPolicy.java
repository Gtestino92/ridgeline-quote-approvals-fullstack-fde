package com.ridgeline.quoteapprovals.config;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Duration;

public record ApprovalPolicy(
        BigDecimal lowConfidenceThreshold,
        BigDecimal specialistMaxDiscountPct,
        BigDecimal managerMaxDiscountPct,
        BigDecimal managerMinNetTotal,
        Duration stockMaxAge,
        Duration reportingMaxAge,
        Duration duplicateWindow
) {
    public ApprovalPolicy {
        requireRange(lowConfidenceThreshold, BigDecimal.ONE, "lowConfidenceThreshold");
        BigDecimal maxPercent = BigDecimal.valueOf(100);
        requireRange(specialistMaxDiscountPct, maxPercent, "specialistMaxDiscountPct");
        requireRange(managerMaxDiscountPct, maxPercent, "managerMaxDiscountPct");
        if (specialistMaxDiscountPct.compareTo(managerMaxDiscountPct) >= 0) {
            throw new IllegalArgumentException("specialistMaxDiscountPct must be below managerMaxDiscountPct");
        }
        if (managerMinNetTotal == null || managerMinNetTotal.signum() <= 0) {
            throw new IllegalArgumentException("managerMinNetTotal must be positive");
        }
        requirePositive(stockMaxAge, "stockMaxAge");
        requirePositive(reportingMaxAge, "reportingMaxAge");
        requirePositive(duplicateWindow, "duplicateWindow");
    }

    public static ApprovalPolicy load(Path path) {
        try {
            ApprovalPolicy policy = YAMLMapper.builder()
                    .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .build().readValue(path.toFile(), ApprovalPolicy.class);
            if (policy == null) {
                throw new IllegalArgumentException("Policy is empty");
            }
            return policy;
        } catch (RuntimeException ex) {
            throw new IllegalStateException("Cannot load approval policy from " + path, ex);
        }
    }

    private static void requireRange(BigDecimal value, BigDecimal max, String name) {
        if (value == null || value.signum() < 0 || value.compareTo(max) > 0) {
            throw new IllegalArgumentException(name + " must be between 0 and " + max);
        }
    }

    private static void requirePositive(Duration value, String name) {
        if (value == null || value.isNegative() || value.isZero()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }
}
