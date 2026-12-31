package com.ridgeline.quoteapprovals.stock;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ridgeline.quoteapprovals.config.RidgelineProperties;
import com.ridgeline.quoteapprovals.draft.DraftQuote;
import com.ridgeline.quoteapprovals.draft.ReviewFlag;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public class StockChecks implements AutoCloseable {
    private static final int BATCH_LIMIT = 50;
    private final RidgelineProperties.Stock settings;
    private final JsonMapper json;
    private final HttpClient http;

    public StockChecks(RidgelineProperties.Stock settings, JsonMapper json) {
        this.settings = settings;
        this.json = json;
        this.http = HttpClient.newBuilder().connectTimeout(settings.connectTimeout()).build();
    }

    public List<ReviewFlag> check(List<DraftQuote.Line> lines, OffsetDateTime referenceTime, Duration maxAge) {
        var parts = lines.stream().map(DraftQuote.Line::partNumber).distinct().toList();
        Map<String, Reading> readings = new HashMap<>();
        Map<String, String> unavailable = new HashMap<>();
        for (int offset = 0; offset < parts.size(); offset += BATCH_LIMIT) {
            List<String> batch = parts.subList(offset, Math.min(offset + BATCH_LIMIT, parts.size()));
            var result = fetch(batch);
            readings.putAll(result.readings());
            if (result.error() != null) {
                batch.forEach(part -> unavailable.put(part, result.error()));
            }
        }

        if (!parts.isEmpty() && unavailable.size() == parts.size()
                && new HashSet<>(unavailable.values()).size() == 1) {
            return List.of(new ReviewFlag(ReviewFlag.Type.STOCK_UNAVAILABLE, null,
                    unavailable.get(parts.getFirst())));
        }
        List<ReviewFlag> flags = new ArrayList<>();
        for (DraftQuote.Line line : lines) {
            String part = line.partNumber();
            var reading = readings.get(part);
            if (unavailable.containsKey(part)) {
                flags.add(new ReviewFlag(ReviewFlag.Type.STOCK_UNAVAILABLE, line.number(),
                        unavailable.get(part) + " for " + part));
            } else if (reading == null) {
                flags.add(new ReviewFlag(ReviewFlag.Type.STOCK_NOT_FOUND, line.number(), "stock not found for " + part));
            } else {
                if (reading.warehouses().values().stream().allMatch(quantity -> quantity == 0)) {
                    flags.add(new ReviewFlag(ReviewFlag.Type.OUT_OF_STOCK, line.number(),
                            "zero stock in all warehouses for " + part));
                }
                if (Duration.between(reading.asOf(), referenceTime).compareTo(maxAge) > 0) {
                    flags.add(new ReviewFlag(ReviewFlag.Type.STALE_STOCK, line.number(),
                            "stock for " + part + " last updated at " + reading.asOf()));
                }
            }
        }
        return List.copyOf(flags);
    }

    private BatchResult fetch(List<String> parts) {
        URI uri = UriComponentsBuilder.fromUriString(settings.baseUrl().toString())
                .pathSegment("v1", "stock").queryParam("part_numbers", "{parts}")
                .encode().buildAndExpand(String.join(",", parts)).toUri();
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(settings.requestTimeout()).GET().build();
        for (int attempt = 1; attempt <= settings.attempts(); attempt++) {
            Duration retryHint = Duration.ZERO;
            try {
                var response = send(request);
                int status = response.statusCode();
                if (status == 200) {
                    return parseResponse(response.body(), parts);
                }
                if (status != 408 && status != 429 && (status < 500 || status >= 600)) {
                    return BatchResult.unavailable("stock unavailable (HTTP " + status + ")");
                }
                retryHint = retryHint(response.body());
            } catch (ExecutionException | TimeoutException ex) {
                // Transport failure or request deadline. Both can recover on retry.
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Stock check interrupted", ex);
            }
            if (attempt < settings.attempts()) {
                Duration backoff = settings.initialBackoff().multipliedBy(attempt == 1 ? 1 : 2);
                pause(backoff.compareTo(retryHint) >= 0 ? backoff : retryHint);
            }
        }
        return BatchResult.unavailable("stock unavailable after retries");
    }

    private HttpResponse<String> send(HttpRequest request)
            throws InterruptedException, ExecutionException, TimeoutException {
        var response = http.sendAsync(request, HttpResponse.BodyHandlers.ofString());
        try {
            return response.get(settings.requestTimeout().toNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException | TimeoutException ex) {
            response.cancel(true);
            throw ex;
        }
    }

    private BatchResult parseResponse(String body, List<String> requested) {
        try {
            BatchResponse response = json.readerFor(BatchResponse.class)
                    .without(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readValue(body);
            if (response == null || response.items() == null || response.notFound() == null) {
                return BatchResult.unavailable("stock unavailable (invalid response)");
            }
            Map<String, Reading> readings = new HashMap<>();
            var unmatched = new HashSet<>(requested);
            for (Reading reading : response.items()) {
                if (reading == null || !unmatched.remove(reading.partNumber()) || reading.asOf() == null
                        || reading.warehouses() == null || reading.warehouses().isEmpty()
                        || reading.warehouses().values().stream().anyMatch(quantity -> quantity == null || quantity < 0)) {
                    return BatchResult.unavailable("stock unavailable (invalid response)");
                }
                readings.put(reading.partNumber(), reading);
            }
            for (String notFound : response.notFound()) {
                if (!unmatched.remove(notFound)) {
                    return BatchResult.unavailable("stock unavailable (invalid response)");
                }
            }
            return new BatchResult(readings, null);
        } catch (JacksonException ex) {
            return BatchResult.unavailable("stock unavailable (invalid response)");
        }
    }

    private Duration retryHint(String body) {
        try {
            JsonNode hintBody = json.readTree(body);
            JsonNode seconds = hintBody == null ? null : hintBody.get("retry_after_seconds");
            if (seconds != null && seconds.isIntegralNumber() && seconds.canConvertToLong() && seconds.longValue() > 0) {
                Duration hint = Duration.ofSeconds(seconds.longValue());
                return hint.compareTo(settings.maxRetryHint()) > 0 ? settings.maxRetryHint() : hint;
            }
        } catch (JacksonException ex) {
            // The response body is optional for backoff.
        }
        return Duration.ZERO;
    }

    @Override
    public void close() {
        http.close();
    }

    private static void pause(Duration delay) {
        try {
            Thread.sleep(delay);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Stock retry interrupted", ex);
        }
    }

    private record BatchResponse(List<Reading> items, @JsonProperty("not_found") List<String> notFound) {
    }

    private record Reading(@JsonProperty("part_number") String partNumber, Map<String, Integer> warehouses,
                           @JsonProperty("as_of") OffsetDateTime asOf) {
    }

    private record BatchResult(Map<String, Reading> readings, String error) {
        static BatchResult unavailable(String error) {
            return new BatchResult(Map.of(), error);
        }
    }
}
