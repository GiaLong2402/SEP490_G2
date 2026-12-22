package com.hbsisms.feature.inventory;

import com.hbsisms.feature.supplier.Supplier;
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
import java.time.Instant;
import java.time.LocalDate;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Phiếu nhập. Thành phẩm: dòng là {@code stock_ledger} ({@code refType = goods_receipt}), nhập ngay.
 * Nguyên liệu: dòng ở {@link GoodsReceiptLine}; tạo phiếu ở trạng thái Chờ nhập, xác nhận mới cộng tồn theo lô.
 */
@Entity
@Table(name = "goods_receipt")
@Getter
@Setter
@NoArgsConstructor
public class GoodsReceipt {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(lombok.AccessLevel.NONE)
    private Long id;

    @Column(nullable = false, unique = true, length = 30)
    private String code;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ReceiptType receiptType = ReceiptType.FINISHED;

    @Column(length = 200)
    private String source;

    /** Nhà cung cấp của phiếu nhập nguyên liệu. Trống ở phiếu thành phẩm và phiếu cũ (chỉ có {@link #source}). */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "supplier_id")
    private Supplier supplier;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "received_by")
    private AppUser receivedBy;

    /** Lúc lập phiếu. Phiếu thành phẩm (và phiếu NVL nhập trước 14/12/2026) bị ghi lại bằng giờ nhập kho. */
    @Column(nullable = false)
    private Instant receivedAt;

    @Column(columnDefinition = "text")
    private String note;

    /** Trống ở phiếu tạo trước Inter 1 dòng 46 → coi là đã hoàn thành (xem {@link #getStatus()}). */
    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private ReceiptStatus status;

    /** Ngày hàng dự kiến về (phiếu chờ nhập). */
    private LocalDate expectedDate;

    /** Lúc xác nhận nhập kho (cộng tồn) hoặc hủy phiếu. */
    private Instant completedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "completed_by")
    private AppUser completedBy;

    /**
     * Lệnh sản xuất sinh phiếu nhập thành phẩm Pending (task 51). Chỉ lưu id để tránh phụ thuộc
     * entity {@code production} từ module inventory.
     */
    @Column(name = "production_order_id", unique = true)
    private Long productionOrderId;

    /**
     * Phiếu NVL mua để phục vụ lệnh sản xuất nào (không bắt buộc, một lệnh có thể nhiều phiếu). Khác
     * {@link #productionOrderId} — cột đó chỉ dành cho phiếu thành phẩm do lệnh sinh ra.
     */
    @Column(name = "for_production_order_id")
    private Long forProductionOrderId;

    /** Mã lệnh ở thời điểm tạo phiếu, để hiển thị không phải tra lại. */
    @Column(name = "for_production_order_code", length = 30)
    private String forProductionOrderCode;

    /** Ngày hàng thực tế về (thủ kho chọn khi nhập kho, mặc định hôm đó). */
    @Column(name = "delivered_on")
    private LocalDate deliveredOn;

    /**
     * Kết quả giao hàng chốt lúc nhập kho: sớm, đúng hẹn, trễ. Phiếu hủy vì nhà cung cấp trễ cũng ghi là trễ.
     * Trống = chưa chốt, hoặc hủy vì lý do của cửa hàng.
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "delivery_status", length = 20)
    private DeliveryStatus deliveryStatus;

    /** Số ngày sớm / trễ so với ngày hẹn ban đầu (0 khi đúng hẹn). */
    @Column(name = "delivery_days")
    private Integer deliveryDays;

    /**
     * Giao thiếu quá mức cho phép: true = chờ Chủ chọn lập phiếu bù hoặc chấp nhận thiếu, false = đã chọn. Trống = không
     * giao thiếu, hoặc phiếu nhập trước khi có bước này.
     */
    @Column(name = "short_pending")
    private Boolean shortPending;

    /** Nhân viên kho đã khai nhập kho, đang chờ Chủ duyệt — tồn chưa cộng. Trống = không có yêu cầu chờ. */
    @Column(name = "completion_pending")
    private Boolean completionPending;

    /**
     * true = phiếu hủy vì hàng không đạt hạn dùng: tính là một phiếu giao thiếu của nhà cung cấp, không tính vào tỷ lệ
     * đúng hẹn. Trống = không phải trường hợp này.
     */
    @Column(name = "shelf_life_rejected")
    private Boolean shelfLifeRejected;

    /** Ngày hẹn dùng để tính sớm / trễ: ngày hẹn ban đầu, phiếu cũ thì lấy ngày hẹn hiện tại. */
    public LocalDate getDueDate() {
        return expectedDate;
    }

    public ReceiptStatus getStatus() {
        return status == null ? ReceiptStatus.COMPLETED : status;
    }

    @PrePersist
    void defaultReceivedAt() {
        if (receivedAt == null) {
            receivedAt = Instant.now();
        }
    }
}
