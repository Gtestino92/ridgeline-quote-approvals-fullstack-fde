package com.ridgeline.quoteapprovals.reporting;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportingLoaderTest {
    private static final Path REPORTING = Path.of("data-pack/reporting_db");
    private final ReportingLoader loader = new ReportingLoader(JsonMapper.builder().build());

    @TempDir
    Path temporary;

    @Test
    void indexesTheOriginalReadOnlySnapshotIncludingQuotedAndOptionalFields() {
        var snapshot = loader.load(REPORTING);

        var product = snapshot.products().get("RL183810");
        assertThat(product.description()).isEqualTo("Deep groove ball bearing 6201-2RS, rubber sealed both sides");
        assertThat(product.listPrice()).isEqualByComparingTo("6.10");
        assertThat(product.replacedBy()).isNull();
        assertThat(snapshot.customers().get("C1001").region()).isEqualTo("Central");
        var key = new ReportingSnapshot.ContractKey("C1001", "RL143309");
        assertThat(snapshot.contractPrices().get(key)).singleElement()
                .satisfies(contract -> assertThat(contract.price()).isEqualByComparingTo("2.54"));
        assertThat(snapshot.approvers().get("U05").role()).isEqualTo(ReportingSnapshot.Role.VP_SALES);
        assertThat(snapshot.exportedAt().toInstant()).isEqualTo(Instant.parse("2026-10-11T07:00:00Z"));
    }

    @Test
    void rejectsDuplicateReportingIds() throws IOException {
        Files.writeString(temporary.resolve("products.csv"), """
                part_number,description,category,unit,list_price,status,replaced_by,primary_warehouse
                P1,"Bearing, sealed",Bearings,EA,3.25,active,,DAL
                P1,Other bearing,Bearings,EA,4.25,active,,DAL
                """);

        assertThatThrownBy(() -> loader.load(temporary))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Duplicate ID P1 in products.csv");
    }
}
