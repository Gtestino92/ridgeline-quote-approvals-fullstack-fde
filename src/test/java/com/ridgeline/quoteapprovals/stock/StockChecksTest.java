package com.ridgeline.quoteapprovals.stock;

import com.ridgeline.quoteapprovals.config.RidgelineProperties;
import com.ridgeline.quoteapprovals.draft.DraftQuote;
import com.ridgeline.quoteapprovals.draft.ReviewFlag;
import com.sun.net.httpserver.HttpExchange;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class StockChecksTest {
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-10-12T09:30:00-05:00");
    private static final Duration MAX_AGE = Duration.ofHours(24);

    @Test
    void separatesMissingZeroAndStaleStockAndOnlyRequestsEachPartOncePerQuote() {
        var requests = new ConcurrentLinkedQueue<String>();
        try (var stub = new StockHttpStub(exchange -> {
            requests.add(exchange.getRequestURI().getQuery());
            reply(exchange, 200, """
                    {
                      "items": [
                        {"part_number":"P1","warehouses":{"DAL":0,"ATL":0},"as_of":"2026-10-12T08:00:00-05:00"},
                        {"part_number":"P2","warehouses":{"ATL":1},"as_of":"2026-10-11T09:29:59-05:00"},
                        {"part_number":"P3","warehouses":{"DAL":1},"as_of":"2026-10-11T09:30:00-05:00"}
                      ],
                      "not_found":["P4"]
                    }
                    """);
        }); var checks = checks(stub, Duration.ofSeconds(2))) {
            var flags = checks.check(List.of(line(1, "P1"), line(2, "P2"), line(3, "P3"),
                    line(4, "P4"), line(5, "P1")), NOW, MAX_AGE);

            assertThat(requests).containsExactly("part_numbers=P1,P2,P3,P4");
            assertThat(flags).extracting(ReviewFlag::type).containsExactly(ReviewFlag.Type.OUT_OF_STOCK,
                    ReviewFlag.Type.STALE_STOCK, ReviewFlag.Type.STOCK_NOT_FOUND, ReviewFlag.Type.OUT_OF_STOCK);
            assertThat(flags).extracting(ReviewFlag::line).containsExactly(1, 2, 4, 5);
        }
    }

    @Test
    void retries503AndReturnsAQuoteLevelFlagWhenExhausted() {
        var requests = new AtomicInteger();
        try (var stub = new StockHttpStub(exchange -> {
            requests.incrementAndGet();
            reply(exchange, 503, "{\"error\":\"service_unavailable\",\"retry_after_seconds\":2}");
        }); var checks = checks(stub, Duration.ofSeconds(2))) {
            var flags = checks.check(List.of(line(1, "P1")), NOW, MAX_AGE);

            assertThat(requests.get()).isEqualTo(3);
            assertThat(flags).containsExactly(new ReviewFlag(ReviewFlag.Type.STOCK_UNAVAILABLE, null,
                    "stock unavailable after retries"));
        }
    }

    @Test
    void retriesWhenTheBodyMissesTheDeadlineAndUsesTheSuccessfulResponse() {
        var requests = new AtomicInteger();
        try (var stub = new StockHttpStub(exchange -> {
            int attempt = requests.incrementAndGet();
            if (attempt != 1) {
                reply(exchange, 200, """
                        {"items":[{"part_number":"P1","warehouses":{"DAL":1},
                          "as_of":"2026-10-12T08:00:00-05:00"}],"not_found":[]}
                        """);
                return;
            }
            try (exchange) {
                exchange.sendResponseHeaders(200, 200);
                Thread.sleep(Duration.ofSeconds(2));
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }); var checks = checks(stub, Duration.ofMillis(600))) {
            assertThat(checks.check(List.of(line(1, "P1")), NOW, MAX_AGE)).isEmpty();
            assertThat(requests.get()).isEqualTo(2);
        }
    }

    @Test
    void chunksRequestsAtFiftyAndKeepsUnavailableFlagsOnTheAffectedLines() {
        var requests = new ConcurrentLinkedQueue<Integer>();
        try (var stub = new StockHttpStub(exchange -> {
            String[] parts = exchange.getRequestURI().getQuery().substring("part_numbers=".length()).split(",");
            requests.add(parts.length);
            if (parts.length == 1) {
                reply(exchange, 503, "{}");
            } else {
                String missing = String.join(",", Arrays.stream(parts).map(part -> "\"" + part + "\"").toList());
                reply(exchange, 200, "{\"items\":[],\"not_found\":[" + missing + "]}");
            }
        }); var checks = checks(stub, Duration.ofSeconds(2))) {
            var lines = IntStream.rangeClosed(1, 51).mapToObj(i -> line(i, "P" + i)).toList();
            var flags = checks.check(lines, NOW, MAX_AGE);

            assertThat(requests).containsExactly(50, 1, 1, 1);
            assertThat(flags).hasSize(51);
            assertThat(flags.getFirst().type()).isEqualTo(ReviewFlag.Type.STOCK_NOT_FOUND);
            assertThat(flags.getLast()).isEqualTo(new ReviewFlag(ReviewFlag.Type.STOCK_UNAVAILABLE, 51,
                    "stock unavailable after retries for P51"));
        }
    }

    private static StockChecks checks(StockHttpStub stub, Duration timeout) {
        var settings = new RidgelineProperties.Stock(stub.baseUrl(), Duration.ofSeconds(1), timeout,
                3, Duration.ofMillis(1), Duration.ofMillis(5));
        return new StockChecks(settings, JsonMapper.builder().build());
    }

    private static DraftQuote.Line line(int line, String part) {
        return new DraftQuote.Line(line, part, "Part", BigDecimal.TEN, "EA", BigDecimal.ONE);
    }

    private static void reply(HttpExchange exchange, int status, String json) throws IOException {
        try (exchange) {
            byte[] body = json.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
        }
    }
}
