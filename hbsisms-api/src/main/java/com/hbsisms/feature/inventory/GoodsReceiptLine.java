package com.hbsisms.feature.inventory;

import com.hbsisms.feature.catalog.ProductVariant;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Dòng phiếu nhập. RAW: gắn {@link RawMaterial}; FINISHED pending từ SX: gắn {@link ProductVariant}.
 * Khi xác nhận nhập NVL điền SL thực nhận, lô, NSX/HSD, đơn giá. Dòng tách nhiều lô: lô / NSX / HSD ở đây là lô hết
 * hạn sớm nhất; đủ các lô nằm ở {@link RawMaterialLot} theo phiếu + nguyên liệu (mỗi nguyên liệu một dòng / phiếu).
 */
@Entity
@Table(name = "goods_receipt_line", indexes = @Index(name = "idx_grl_receipt", columnList = "goods_receipt_id"))
@Getter
@Setter
@NoArgsConstructor
public class GoodsReceiptLine {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(lombok.AccessLevel.NONE)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "goods_receipt_id", nullable = false)
    private GoodsReceipt receipt;

    /** Phiếu NVL — bắt buộc; phiếu TP pending — trống. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "raw_material_id")
    private RawMaterial rawMaterial;

    /** Phiếu TP pending từ lệnh SX. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "product_variant_id")
    private ProductVariant productVariant;

    @Column(nullable = false)
    private int lineNo;

    @Column(nullable = false, precision = 12, scale = 3)
    private BigDecimal qtyExpected;

    /** Trống khi phiếu còn chờ nhập. */
    @Column(precision = 12, scale = 3)
    private BigDecimal qtyReceived;

    /** Số nhà cung cấp thật sự giao, chỉ ghi khi giao dư quá mức cho phép; trống = đúng bằng {@link #qtyReceived}. */
    @Column(precision = 12, scale = 3)
    private BigDecimal qtyDelivered;

    /** Phần giao dư chưa vào tồn, chờ Chủ nhập thêm hoặc không lấy; trống = không còn gì chờ. */
    @Column(precision = 12, scale = 3)
    private BigDecimal qtyExcessPending;

    /** Đơn giá phần dư Chủ nhập thêm, chỉ ghi khi khác {@link #unitPrice}. */
    @Column(precision = 14, scale = 2)
    private BigDecimal excessUnitPrice;

    /** Mức lệch số lượng cho phép (%) lúc nhập kho, để đổi Cấu hình không đổi kết quả phiếu đã nhập; trống = phiếu cũ. */
    @Column(precision = 5, scale = 2)
    private BigDecimal qtyTolerancePercent;

    /** Số ngày hạn sử dụng tối thiểu lúc nhập kho, để đổi Cấu hình không đổi kết quả phiếu đã nhập; trống = không xét hoặc phiếu cũ. */
    private Integer minShelfLifeDays;

    @Column(length = 40)
    private String lotCode;

    private LocalDate mfgDate;

    private LocalDate expDate;

    @Column(precision = 14, scale = 2)
    private BigDecimal unitPrice;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "raw_lot_id")
    private RawMaterialLot rawLot;

    /** Số nhà cung cấp đã giao: nhiều hơn số vào tồn khi giao dư mà Chủ chưa lấy hoặc không lấy. */
    public BigDecimal getDeliveredOrReceived() {
        return qtyDelivered == null ? qtyReceived : qtyDelivered;
    }

    /** Tiền của dòng = thực nhận × đơn giá, phần dư nhập thêm giá khác thì tính theo giá đó; null = chưa đủ số liệu. */
    public BigDecimal getAmount() {
        if (qtyReceived == null || unitPrice == null) {
            return null;
        }
        BigDecimal amount = qtyReceived.multiply(unitPrice);
        return excessUnitPrice == null
                ? amount
                : amount.add(qtyReceived.subtract(qtyExpected).multiply(excessUnitPrice.subtract(unitPrice)));
    }

    public boolean hasPendingExcess() {
        return qtyExcessPending != null && qtyExcessPending.signum() > 0;
    }
}
