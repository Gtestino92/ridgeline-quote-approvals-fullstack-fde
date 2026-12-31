package com.ridgeline.quoteapprovals.draft;

import com.ridgeline.quoteapprovals.config.ApprovalPolicy;
import com.ridgeline.quoteapprovals.config.RidgelineProperties;
import com.ridgeline.quoteapprovals.reporting.ReportingSnapshot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;

@Service
public class DraftImport {
    private static final Logger log = LoggerFactory.getLogger(DraftImport.class);
    private final RidgelineProperties properties;
    private final ReportingSnapshot snapshot;
    private final DraftLoader drafts;
    private final DraftIntake intake;
    private final RoutingOutput output;

    DraftImport(RidgelineProperties properties, ReportingSnapshot snapshot, DraftLoader drafts,
                DraftIntake intake, RoutingOutput output) {
        this.properties = properties;
        this.snapshot = snapshot;
        this.drafts = drafts;
        this.intake = intake;
        this.output = output;
    }

    // This serializes check-and-insert within the local monolith, while each intake has its own transaction.
    public synchronized void run(Path inputPath, Path outputPath) throws IOException {
        var policy = ApprovalPolicy.load(properties.policyPath());
        var results = drafts.load(inputPath, snapshot, policy);
        var persisted = new ArrayList<String>();
        for (var input : results) {
            intake.accept(input, snapshot, policy).ifPresent(persisted::add);
        }
        int failed = results.size() - persisted.size();
        if (failed == 0) {
            output.write(outputPath, persisted);
            log.info("Draft import finished: {} results written to {}", persisted.size(), outputPath);
        } else {
            log.warn("Draft import finished: {} persisted results, {} errors; skipped routing export",
                    persisted.size(), failed);
        }
    }
}
