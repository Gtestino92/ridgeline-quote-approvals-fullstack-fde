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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

@Entity
@Table(name = "draft_audit_events", indexes = @Index(columnList = "draft_id"))
public class DraftAuditEvent {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "draft_id")
    private String draftId;
    @Column(nullable = false)
    private String actorId;
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false)
    private Action action;
    @Column(nullable = false, secondPrecision = 9)
    private Instant occurredAt;
    @Enumerated(EnumType.STRING)
    private WorkflowStatus beforeStatus;
    @Enumerated(EnumType.STRING)
    private WorkflowStatus afterStatus;
    @Lob
    @Column(nullable = false)
    private String detail;

    protected DraftAuditEvent() {
    }

    public DraftAuditEvent(String draftId, String actorId, Action action, Instant occurredAt,
                           WorkflowStatus beforeStatus, WorkflowStatus afterStatus, String detail) {
        this.draftId = draftId;
        this.actorId = actorId;
        this.action = action;
        this.occurredAt = occurredAt;
        this.beforeStatus = beforeStatus;
        this.afterStatus = afterStatus;
        this.detail = detail;
    }

    public enum Action {
        RECEIVED, ROUTED, DUPLICATE_DETECTED, VALIDATION_FAILED, PROCESSING_FAILED, APPROVE, REJECT
    }

    public String actorId() {
        return actorId;
    }

    public Action action() {
        return action;
    }

    public Instant occurredAt() {
        return occurredAt;
    }

    public WorkflowStatus beforeStatus() {
        return beforeStatus;
    }

    public WorkflowStatus afterStatus() {
        return afterStatus;
    }

    public String detail() {
        return detail;
    }
}
