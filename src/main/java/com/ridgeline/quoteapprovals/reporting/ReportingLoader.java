package com.ridgeline.quoteapprovals.reporting;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ridgeline.quoteapprovals.reporting.ReportingSnapshot.Approver;
import com.ridgeline.quoteapprovals.reporting.ReportingSnapshot.ContractKey;
import com.ridgeline.quoteapprovals.reporting.ReportingSnapshot.ContractPrice;
import com.ridgeline.quoteapprovals.reporting.ReportingSnapshot.Customer;
import com.ridgeline.quoteapprovals.reporting.ReportingSnapshot.Product;
import com.ridgeline.quoteapprovals.reporting.ReportingSnapshot.Role;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVRecord;
import org.apache.commons.csv.DuplicateHeaderMode;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

@Component
public class ReportingLoader {
    private static final CSVFormat FORMAT = CSVFormat.RFC4180.builder()
            .setHeader()
            .setSkipHeaderRecord(true)
            .setDuplicateHeaderMode(DuplicateHeaderMode.DISALLOW)
            .get();

    private final JsonMapper json;

    public ReportingLoader(JsonMapper json) {
        this.json = json;
    }

    public ReportingSnapshot load(Path directory) {
        var products = index(read(directory.resolve("products.csv"),
                "part_number,description,category,unit,list_price,status,replaced_by,primary_warehouse",
                ReportingLoader::product), Product::partNumber, "products.csv");
        var customers = index(read(directory.resolve("customers.csv"), "customer_id,name,region,pricing_tier",
                ReportingLoader::customer), Customer::id, "customers.csv");
        var approvers = index(read(directory.resolve("approvers.csv"),
                "approver_id,name,role,region,backup_approver_id,out_of_office_from,out_of_office_to",
                ReportingLoader::approver), Approver::id, "approvers.csv");
        var contracts = read(directory.resolve("contract_prices.csv"),
                "customer_id,part_number,contract_price,valid_from,valid_to", ReportingLoader::contract);
        Map<ContractKey, List<ContractPrice>> contractsByKey = new HashMap<>();
        for (ContractPrice contract : contracts) {
            var key = contract.key();
            if (!customers.containsKey(key.customerId()) || !products.containsKey(key.partNumber())) {
                throw new IllegalStateException("contract_prices.csv refers to an unknown customer or product: " + key);
            }
            contractsByKey.computeIfAbsent(key, ignored -> new ArrayList<>()).add(contract);
        }
        contractsByKey.replaceAll(ReportingLoader::sortContractPeriods);
        return new ReportingSnapshot(products, customers, Map.copyOf(contractsByKey), approvers,
                exportTimestamp(directory.resolve("export_metadata.json")));
    }

    private static List<ContractPrice> sortContractPeriods(ContractKey key, List<ContractPrice> periods) {
        periods.sort(Comparator.comparing(ContractPrice::validFrom));
        for (int i = 1; i < periods.size(); i++) {
            if (!periods.get(i).validFrom().isAfter(periods.get(i - 1).validTo())) {
                throw new IllegalStateException("Overlapping contract periods in contract_prices.csv for " + key);
            }
        }
        return List.copyOf(periods);
    }

    private OffsetDateTime exportTimestamp(Path path) {
        try {
            ExportMetadata metadata = json.readValue(path.toFile(), ExportMetadata.class);
            if (metadata == null || metadata.exportedAt() == null) {
                throw new IllegalArgumentException("exported_at is required");
            }
            return metadata.exportedAt();
        } catch (RuntimeException ex) {
            throw new IllegalStateException("Cannot load reporting metadata from " + path, ex);
        }
    }

    private record ExportMetadata(String source, @JsonProperty("exported_at") OffsetDateTime exportedAt,
                                  List<String> tables, String note) {
    }

    private static Product product(CSVRecord row) {
        return new Product(required(row, "part_number"), required(row, "description"), required(row, "category"),
                required(row, "unit"), price(row, "list_price"), required(row, "status"),
                optional(row, "replaced_by"), required(row, "primary_warehouse"));
    }

    private static Customer customer(CSVRecord row) {
        return new Customer(required(row, "customer_id"), required(row, "name"), required(row, "region"),
                required(row, "pricing_tier"));
    }

    private static ContractPrice contract(CSVRecord row) {
        var key = new ContractKey(required(row, "customer_id"), required(row, "part_number"));
        LocalDate from = LocalDate.parse(required(row, "valid_from"));
        LocalDate to = LocalDate.parse(required(row, "valid_to"));
        if (to.isBefore(from)) {
            throw new IllegalArgumentException("valid_to precedes valid_from");
        }
        return new ContractPrice(key, price(row, "contract_price"), from, to);
    }

    private static Approver approver(CSVRecord row) {
        LocalDate from = optionalDate(row, "out_of_office_from");
        LocalDate to = optionalDate(row, "out_of_office_to");
        if ((from == null) != (to == null) || (from != null && to.isBefore(from))) {
            throw new IllegalArgumentException("Out-of-office dates must form a complete, ordered date range");
        }
        Role role = Role.valueOf(required(row, "role").toUpperCase(Locale.ROOT));
        return new Approver(required(row, "approver_id"), required(row, "name"), role, required(row, "region"),
                optional(row, "backup_approver_id"), from, to);
    }

    private static <T> List<T> read(Path path, String headers, Function<CSVRecord, T> rowMapper) {
        List<T> records = new ArrayList<>();
        try (var reader = Files.newBufferedReader(path); var parser = FORMAT.parse(reader)) {
            for (String column : headers.split(",")) {
                if (!parser.getHeaderMap().containsKey(column)) {
                    throw new IllegalStateException(path + " is missing column " + column);
                }
            }
            for (CSVRecord row : parser) {
                try {
                    if (!row.isConsistent()) {
                        throw new IllegalArgumentException("Incorrect number of columns");
                    }
                    records.add(rowMapper.apply(row));
                } catch (IllegalArgumentException | DateTimeException ex) {
                    throw new IllegalStateException(path + " record " + row.getRecordNumber()
                            + ": " + ex.getMessage(), ex);
                }
            }
        } catch (IOException | UncheckedIOException | IllegalArgumentException ex) {
            throw new IllegalStateException("Cannot read reporting CSV " + path, ex);
        }
        return records;
    }

    private static <T> Map<String, T> index(List<T> rows, Function<T, String> key, String file) {
        Map<String, T> indexed = new HashMap<>();
        for (T row : rows) {
            String id = key.apply(row);
            if (indexed.putIfAbsent(id, row) != null) {
                throw new IllegalStateException("Duplicate ID " + id + " in " + file);
            }
        }
        return Map.copyOf(indexed);
    }

    private static String optional(CSVRecord row, String column) {
        String value = row.get(column);
        return value.isBlank() ? null : value;
    }

    private static String required(CSVRecord row, String column) {
        String value = optional(row, column);
        if (value == null) {
            throw new IllegalArgumentException(column + " is required");
        }
        return value;
    }

    private static BigDecimal price(CSVRecord row, String column) {
        BigDecimal value = new BigDecimal(required(row, column));
        if (value.signum() < 0) {
            throw new IllegalArgumentException(column + " cannot be negative");
        }
        return value;
    }

    private static LocalDate optionalDate(CSVRecord row, String column) {
        String value = optional(row, column);
        return value == null ? null : LocalDate.parse(value);
    }
}
