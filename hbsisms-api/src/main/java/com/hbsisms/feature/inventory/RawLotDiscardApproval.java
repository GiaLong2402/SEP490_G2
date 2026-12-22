package com.hbsisms.feature.inventory;

import com.hbsisms.feature.approval.ApprovalStatus;
import com.hbsisms.feature.user.AppUser;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Yêu cầu bỏ lô nguyên liệu của nhân viên kho; tồn chỉ bị trừ sau khi Chủ duyệt. */
@Entity
@Table(name = "raw_lot_discard_approval")
@Getter
@Setter
@NoArgsConstructor
public class RawLotDiscardApproval {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(lombok.AccessLevel.NONE)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "raw_material_lot_id", nullable = false)
    private RawMaterialLot lot;

    /** Số lượng xin bỏ; lô hết hạn = toàn bộ phần còn lúc gửi (lúc duyệt vẫn bỏ hết phần còn). */
    @Column(nullable = false, precision = 12, scale = 3)
    private BigDecimal qty;

    /** {@code expired} / {@code damaged} / {@code other}. */
    @Column(nullable = false, length = 20)
    private String reason;

    @Column(columnDefinition = "text")
    private String note;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ApprovalStatus status = ApprovalStatus.PENDING;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "requested_by")
    private AppUser requestedBy;

    @Column(nullable = false)
    private Instant requestedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "reviewed_by")
    private AppUser reviewedBy;

    private Instant reviewedAt;

    @Column(columnDefinition = "text")
    private String reviewNote;

    @PrePersist
    void defaultRequestedAt() {
        if (requestedAt == null) {
            requestedAt = Instant.now();
        }
    }
}
