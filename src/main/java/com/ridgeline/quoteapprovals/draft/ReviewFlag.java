package com.ridgeline.quoteapprovals.draft;

public record ReviewFlag(Type type, Integer line, String reason) {
    public enum Type {
        LOW_EXTRACTION_CONFIDENCE,
        EXPIRED_CONTRACT,
        OUT_OF_STOCK,
        STOCK_NOT_FOUND,
        STOCK_UNAVAILABLE,
        STALE_STOCK,
        STALE_PRICING
    }
}
