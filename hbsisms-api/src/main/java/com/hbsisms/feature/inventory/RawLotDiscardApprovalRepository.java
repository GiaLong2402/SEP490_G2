package com.hbsisms.feature.inventory;

import com.hbsisms.feature.approval.ApprovalStatus;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RawLotDiscardApprovalRepository extends JpaRepository<RawLotDiscardApproval, Long> {

    @Query("""
            select r from RawLotDiscardApproval r
            join fetch r.lot l
            join fetch l.rawMaterial
            where r.id = :id
            """)
    Optional<RawLotDiscardApproval> findDetailedById(@Param("id") Long id);

    boolean existsByLot_IdAndStatus(Long lotId, ApprovalStatus status);

    @Query("""
            select r from RawLotDiscardApproval r
            where r.lot.id in :lotIds and r.status = :status
            """)
    List<RawLotDiscardApproval> findByLotIdsAndStatus(
            @Param("lotIds") Collection<Long> lotIds, @Param("status") ApprovalStatus status);
}
