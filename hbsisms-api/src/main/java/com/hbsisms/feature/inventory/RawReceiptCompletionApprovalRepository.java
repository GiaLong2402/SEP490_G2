package com.hbsisms.feature.inventory;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RawReceiptCompletionApprovalRepository extends JpaRepository<RawReceiptCompletionApproval, Long> {

    @Query("""
            select r from RawReceiptCompletionApproval r
            join fetch r.receipt
            left join fetch r.requestedBy
            where r.id = :id
            """)
    Optional<RawReceiptCompletionApproval> findDetailedById(@Param("id") Long id);

    @Query("""
            select r from RawReceiptCompletionApproval r
            join fetch r.receipt
            left join fetch r.requestedBy
            where r.receipt.id = :receiptId and r.status = com.hbsisms.feature.approval.ApprovalStatus.PENDING
            """)
    Optional<RawReceiptCompletionApproval> findPendingByReceiptId(@Param("receiptId") Long receiptId);
}
