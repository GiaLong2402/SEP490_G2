package com.hbsisms.feature.costing;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Lịch sử từng lần nhập/xuất giá vốn bình quân: tiền, ngày CT, bình quân sau giao dịch.
 */
@Entity
@Table(
        name = "cost_movement",
        indexes = {
            @Index(name = "idx_cost_mov_item_time", columnList = "item_type, item_id, moved_at"),
            @Index(name = "idx_cost_mov_moved_at", columnList = "moved_at")
        })
@Getter
@Setter
@NoArgsConstructor
public class CostMovement {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(lombok.AccessLevel.NONE)
    private Long id;

    @Column(name = "moved_at", nullable = false)
    private Instant movedAt;

    /** Ngày chứng từ (theo lịch vận hành). */
    @Column(name = "doc_date", nullable = false)
    private LocalDate docDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "item_type", nullable = false, length = 20)
    private CostItemType itemType;

    @Column(name = "item_id", nullable = false)
    private Long itemId;

    @Enumerated(EnumType.STRING)
    @Column(name = "direction", nullable = false, length = 10)
    private CostMovementDirection direction;

    @Column(name = "qty", nullable = false, precision = 14, scale = 3)
    private BigDecimal qty;

    @Column(name = "unit_cost", nullable = false, precision = 14, scale = 2)
    private BigDecimal unitCost;

    @Column(name = "value", nullable = false, precision = 14, scale = 2)
    private BigDecimal value;

    @Column(name = "avg_after", precision = 14, scale = 2)
    private BigDecimal avgAfter;

    @Column(name = "qty_after", nullable = false, precision = 14, scale = 3)
    private BigDecimal qtyAfter;

    @Column(name = "value_after", nullable = false, precision = 14, scale = 2)
    private BigDecimal valueAfter;

    @Column(name = "ref_type", length = 40)
    private String refType;

    @Column(name = "ref_id")
    private Long refId;

    /** Kỳ OPEN tại thời điểm ghi (null nếu chưa mở kỳ). */
    @Column(name = "period_id")
    private Long periodId;
}
