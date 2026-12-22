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

/**
 * Nhân viên kho khai nhập kho một phiếu nguyên liệu; tồn chỉ được cộng khi Chủ duyệt. Dữ liệu khai (số thực nhận,
 * lô, NSX/HSD, đơn giá, ngày hàng về) lưu nguyên dạng JSON để lúc duyệt nhập đúng như đã khai.
 */
@Entity
@Table(name = "raw_receipt_completion_approval")
@Getter
@Setter
@NoArgsConstructor
public class RawReceiptCompletionApproval {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(lombok.AccessLevel.NONE)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "goods_receipt_id", nullable = false)
    private GoodsReceipt receipt;

    /** {@link com.hbsisms.feature.inventory.dto.RawReceiptCompleteRequest} dạng JSON. */
    @Column(nullable = false, columnDefinition = "text")
    private String payload;

    /** Tổng tiền theo số thực nhận × đơn giá lúc khai — để Chủ xem nhanh. */
    @Column(precision = 16, scale = 2)
    private BigDecimal totalAmount;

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
