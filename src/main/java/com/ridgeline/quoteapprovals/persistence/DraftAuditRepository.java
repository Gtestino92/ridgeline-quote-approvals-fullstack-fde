package com.ridgeline.quoteapprovals.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface DraftAuditRepository extends JpaRepository<DraftAuditEvent, Long> {
    List<DraftAuditEvent> findByDraftIdOrderByIdAsc(String draftId);
}
