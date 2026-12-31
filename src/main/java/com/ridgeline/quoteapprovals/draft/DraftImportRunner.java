package com.ridgeline.quoteapprovals.draft;

import com.ridgeline.quoteapprovals.config.RidgelineProperties;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;

@Component
@ConditionalOnProperty(prefix = "ridgeline", name = "import-enabled", havingValue = "true")
class DraftImportRunner implements ApplicationRunner {
    private final RidgelineProperties properties;
    private final DraftImport drafts;

    DraftImportRunner(RidgelineProperties properties, DraftImport drafts) {
        this.properties = properties;
        this.drafts = drafts;
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        drafts.run(properties.draftsPath(), properties.outputPath());
    }
}
