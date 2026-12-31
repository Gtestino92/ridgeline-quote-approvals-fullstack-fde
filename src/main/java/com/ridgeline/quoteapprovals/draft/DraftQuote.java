package com.ridgeline.quoteapprovals.draft;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

public record DraftQuote(
        @JsonProperty("draft_id") String id,
        @JsonProperty("rfq_id") String rfqId,
        @JsonProperty("customer_id") String customerId,
        @JsonProperty("created_at") OffsetDateTime createdAt,
        @JsonProperty("prepared_by") String preparedBy,
        @JsonProperty("proposed_discount_pct") BigDecimal proposedDiscountPct,
        List<Line> lines,
        String note
) {
    public record Line(
            @JsonProperty("line") Integer number,
            @JsonProperty("part_number") String partNumber,
            String description,
            BigDecimal quantity,
            String unit,
            @JsonProperty("extraction_confidence") BigDecimal extractionConfidence
    ) {
    }
}
