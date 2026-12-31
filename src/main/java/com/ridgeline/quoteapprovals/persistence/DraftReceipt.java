package com.ridgeline.quoteapprovals.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "draft_receipts", indexes = @Index(columnList = "rfq_id, source_received_at"))
public class DraftReceipt {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "draft_id", nullable = false, unique = true)
    private String draftId;
    @Column(name = "rfq_id", nullable = false)
    private String rfqId;
    @Column(name = "source_received_at", nullable = false, secondPrecision = 9)
    private Instant sourceReceivedAt;
    @Column(nullable = false, secondPrecision = 9)
    private Instant receivedAt;
    @Lob
    @Column(nullable = false)
    private String canonicalLines;
    @Lob
    @Column(nullable = false)
    private String draftJson;
    @Lob
    private String initialResultJson;
    private String duplicateOf;
    @Enumerated(EnumType.STRING)
    private WorkflowStatus workflowStatus;

    protected DraftReceipt() {
    }

    public DraftReceipt(String draftId, String rfqId, Instant sourceReceivedAt, Instant receivedAt,
                        String canonicalLines, String draftJson, String initialResultJson, String duplicateOf) {
        this.draftId = draftId;
        this.rfqId = rfqId;
        this.sourceReceivedAt = sourceReceivedAt;
        this.receivedAt = receivedAt;
        this.canonicalLines = canonicalLines;
        this.draftJson = draftJson;
        this.initialResultJson = initialResultJson;
        this.duplicateOf = duplicateOf;
        this.workflowStatus = duplicateOf == null ? WorkflowStatus.PENDING_SPECIALIST : null;
    }

    public String draftId() {
        return draftId;
    }

    public String canonicalLines() {
        return canonicalLines;
    }

    public String initialResultJson() {
        return initialResultJson;
    }

    public String draftJson() {
        return draftJson;
    }

    public String duplicateOf() {
        return duplicateOf;
    }

    public WorkflowStatus workflowStatus() {
        return workflowStatus;
    }

    public void transitionTo(WorkflowStatus status) {
        this.workflowStatus = status;
    }
}
