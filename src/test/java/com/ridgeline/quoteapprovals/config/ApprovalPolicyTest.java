package com.ridgeline.quoteapprovals.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ApprovalPolicyTest {
    @TempDir
    Path temporary;

    @Test
    void loadsThresholdsAndWindowsFromExternalPolicy() {
        var policy = ApprovalPolicy.load(Path.of("config/approval-policy.yaml"));

        assertThat(policy.lowConfidenceThreshold()).isEqualByComparingTo("0.85");
        assertThat(policy.reportingMaxAge()).isEqualTo(Duration.ofHours(36));
        assertThat(policy.duplicateWindow()).isEqualTo(Duration.ofHours(24));
    }

    @Test
    void rejectsDiscountThresholdsInTheWrongOrder() throws IOException {
        Path path = temporary.resolve("policy.yaml");
        Files.writeString(path, """
                lowConfidenceThreshold: 0.85
                specialistMaxDiscountPct: 25
                managerMaxDiscountPct: 15
                managerMinNetTotal: 25000
                stockMaxAge: PT24H
                reportingMaxAge: PT36H
                duplicateWindow: PT24H
                """);

        assertThatThrownBy(() -> ApprovalPolicy.load(path))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(path.toString())
                .hasRootCauseMessage("specialistMaxDiscountPct must be below managerMaxDiscountPct");
    }
}
