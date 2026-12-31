package com.ridgeline.quoteapprovals.persistence;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface DraftReceiptRepository extends JpaRepository<DraftReceipt, Long> {
    Optional<DraftReceipt> findByDraftId(String draftId);

    List<DraftReceipt> findAllByDraftIdIn(Collection<String> draftIds);

    @Query("""
            select receipt from DraftReceipt receipt
            where receipt.workflowStatus is not null and (:status is null or receipt.workflowStatus = :status)
            order by receipt.id
            """)
    List<DraftReceipt> findReviewable(@Param("status") WorkflowStatus status);

    Optional<DraftReceipt> findByDraftIdAndWorkflowStatusIsNotNull(String draftId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select receipt from DraftReceipt receipt
            where receipt.draftId = :draftId and receipt.workflowStatus is not null
            """)
    Optional<DraftReceipt> lockReviewable(@Param("draftId") String draftId);

    List<DraftReceipt> findByRfqIdAndSourceReceivedAtBetweenOrderBySourceReceivedAtDescIdDesc(
            String rfqId, Instant earliest, Instant latest);
}
