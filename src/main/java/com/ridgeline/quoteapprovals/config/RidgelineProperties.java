package com.ridgeline.quoteapprovals.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.time.OffsetDateTime;

@Validated
@ConfigurationProperties("ridgeline")
public record RidgelineProperties(
        @NotNull Path draftsPath,
        @NotNull Path reportingPath,
        @NotNull Path policyPath,
        @NotNull Path outputPath,
        @NotNull OffsetDateTime referenceTime,
        boolean importEnabled,
        @NotNull @Valid Stock stock
) {
    public record Stock(
            @NotNull URI baseUrl,
            @NotNull Duration connectTimeout,
            @NotNull Duration requestTimeout,
            @Positive int attempts,
            @NotNull Duration initialBackoff,
            @NotNull Duration maxRetryHint
    ) {
        @AssertTrue(message = "stock durations must be positive")
        public boolean isTimingValid() {
            return positive(connectTimeout) && positive(requestTimeout)
                    && positive(initialBackoff) && positive(maxRetryHint);
        }

        @AssertTrue(message = "stock base URL must be an HTTP(S) URL with a host")
        public boolean isBaseUrlValid() {
            return baseUrl != null && baseUrl.getHost() != null
                    && ("http".equalsIgnoreCase(baseUrl.getScheme()) || "https".equalsIgnoreCase(baseUrl.getScheme()));
        }

        private static boolean positive(Duration value) {
            return value != null && value.compareTo(Duration.ZERO) > 0;
        }
    }
}
