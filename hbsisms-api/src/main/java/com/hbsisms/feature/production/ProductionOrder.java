package com.hbsisms.feature.production;

import com.hbsisms.common.persistence.AuditableEntity;
import com.hbsisms.feature.catalog.Product;
import com.hbsisms.feature.catalog.ProductVariant;
import com.hbsisms.feature.inventory.GoodsReceipt;
import com.hbsisms.feature.production.dto.ProductionOrderCompleteRequest;
import com.hbsisms.feature.sales.OrderState;
import com.hbsisms.feature.sales.SalesOrder;
import com.hbsisms.feature.user.AppUser;
import jakarta.persistence.CascadeType;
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
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Lệnh sản xuất (Inter 1 dòng 48–49). */
@Entity
@Table(name = "production_order")
@Getter
@Setter
@NoArgsConstructor
public class ProductionOrder extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(lombok.AccessLevel.NONE)
    private Long id;

    @Column(nullable = false, unique = true, length = 30)
    private String code;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;

    @Column(name = "planned_qty", nullable = false, precision = 14, scale = 4)
    private BigDecimal plannedQty;

    @Column(name = "planned_due_date")
    private LocalDate plannedDueDate;

    @Column(columnDefinition = "text")
    private String note;

    /** Chi phí SX dự kiến do người dùng nhập. */
    @Column(name = "estimated_production_cost", precision = 14, scale = 2)
    private BigDecimal estimatedProductionCost;

    /** Chi phí NVL tạm tính (server). */
    @Column(name = "estimated_material_cost", precision = 14, scale = 2)
    private BigDecimal estimatedMaterialCost = BigDecimal.ZERO;

    /** SL thành phẩm thực tế đạt (task 51). */
    @Column(name = "actual_qty", precision = 14, scale = 4)
    private BigDecimal actualQty;

    /** Chi phí SX thực tế do xưởng nhập (task 51). */
    @Column(name = "actual_production_cost", precision = 14, scale = 2)
    private BigDecimal actualProductionCost;

    /** Chi phí NVL thực tế sau khi xuất (task 50) — giá tạm trong tháng. */
    @Column(name = "actual_material_cost", precision = 14, scale = 2)
    private BigDecimal actualMaterialCost;

    /** Chi phí NVL chốt sau khóa sổ (kg × ĐG tháng). */
    @Column(name = "material_cost_final", precision = 14, scale = 2)
    private BigDecimal materialCostFinal;

    /** OH tháng đã chia vào lệnh lúc khóa sổ. */
    @Column(name = "overhead_allocated", precision = 14, scale = 2)
    private BigDecimal overheadAllocated;

    /** Giá vốn / khay chốt sau khóa sổ. */
    @Column(name = "unit_cost_final", precision = 14, scale = 2)
    private BigDecimal unitCostFinal;

    /** Kỳ giá vốn đã chốt số trên lệnh (null nếu chưa khóa sổ gắn lệnh). */
    @Column(name = "cost_closed_period_id")
    private Long costClosedPeriodId;

    /** Ngày làm xong (NSX lô TP khi nhập kho). */
    @Column(name = "finished_date")
    private LocalDate finishedDate;

    /** Số khay hỏng lúc làm — không vào kho, không qua Báo hỏng. */
    @Column(name = "defect_qty", precision = 14, scale = 4)
    private BigDecimal defectQty;

    @Column(name = "defect_reason", columnDefinition = "text")
    private String defectReason;

    /** URL ảnh minh chứng khay hỏng (Cloudinary) — bắt buộc khi có defectQty. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "defect_proof_image_urls")
    private List<String> defectProofImageUrls = new ArrayList<>();

    /** Chủ duyệt hàng hỏng: đang chờ thì cả lệnh đứng yên ở IN_PROGRESS. */
    @Enumerated(EnumType.STRING)
    @Column(name = "defect_review_status", length = 20)
    private DefectReviewStatus defectReviewStatus;

    /** Nguyên bản báo làm xong kho gửi duyệt — Chủ duyệt thì chạy tiếp đúng bản này. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "defect_submission")
    private ProductionOrderCompleteRequest defectSubmission;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "defect_submitted_by")
    private AppUser defectSubmittedBy;

    @Column(name = "defect_submitted_at")
    private Instant defectSubmittedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "defect_reviewed_by")
    private AppUser defectReviewedBy;

    @Column(name = "defect_reviewed_at")
    private Instant defectReviewedAt;

    @Column(name = "defect_reject_reason", columnDefinition = "text")
    private String defectRejectReason;

    /** Lý do hủy lệnh ("Lý do chọn nhanh: ghi chú") — null với lệnh hủy trước khi bắt buộc ghi. */
    @Column(name = "cancel_reason", columnDefinition = "text")
    private String cancelReason;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "cancelled_by")
    private AppUser cancelledBy;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "finished_variant_id")
    private ProductVariant finishedVariant;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "finished_receipt_id", unique = true)
    private GoodsReceipt finishedReceipt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ProductionOrderStatus status = ProductionOrderStatus.DRAFT;

    /** Đơn đặt trước (cọc) gắn với lệnh SX phần thiếu — null nếu SX độc lập. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "sales_order_id")
    private SalesOrder salesOrder;

    /**
     * Đơn đặt cọc đang chờ hàng từ lệnh này → không ai được hủy lệnh, nếu không đơn kẹt ở Đang sản xuất.
     * Đơn đã hủy hoặc đã đủ hàng thì lệnh hủy được như thường.
     */
    public boolean isNeededBySalesOrder() {
        return salesOrder != null && salesOrder.getState() == OrderState.IN_PRODUCTION;
    }

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by")
    private AppUser createdBy;

    @Column(name = "approved_at")
    private Instant approvedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "approved_by")
    private AppUser approvedBy;

    @OneToMany(mappedBy = "productionOrder", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("sortOrder ASC, id ASC")
    private List<ProductionOrderMaterialLine> materialLines = new ArrayList<>();

    /** Quy cách khay khóa lúc kế hoạch (số khay vật lý). */
    @OneToMany(mappedBy = "productionOrder", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("sortOrder ASC, id ASC")
    private List<ProductionOrderPlannedPack> plannedPacks = new ArrayList<>();

    @OneToOne(mappedBy = "productionOrder", fetch = FetchType.LAZY)
    private MaterialIssue materialIssue;

    public void replaceMaterialLines(List<ProductionOrderMaterialLine> lines) {
        materialLines.clear();
        int order = 0;
        for (ProductionOrderMaterialLine line : lines) {
            line.setProductionOrder(this);
            line.setSortOrder(order++);
            materialLines.add(line);
        }
    }

    public void replacePlannedPacks(List<ProductionOrderPlannedPack> packs) {
        plannedPacks.clear();
        int order = 0;
        for (ProductionOrderPlannedPack pack : packs) {
            pack.setProductionOrder(this);
            pack.setSortOrder(order++);
            plannedPacks.add(pack);
        }
    }

    public boolean allMaterialsSufficient() {
        return materialLines.stream().allMatch(ProductionOrderMaterialLine::isSufficient);
    }

    public boolean hasPlannedPacks() {
        return plannedPacks != null && !plannedPacks.isEmpty();
    }
}
