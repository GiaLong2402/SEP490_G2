package com.hbsisms.feature.sales;

import com.hbsisms.feature.catalog.ProductVariant;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

/**
 * Order line; {@code unitPrice} is a sell-price snapshot at place time;
 * {@code unitCost} is a COGS snapshot at stock OUT (weighted avg by lot).
 */
@Entity
@Table(name = "sales_order_line", indexes = @Index(name = "idx_orderline_order", columnList = "order_id"))
@Getter
@Setter
@NoArgsConstructor
public class SalesOrderLine {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    @Setter(AccessLevel.PACKAGE)
    private SalesOrder order;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "variant_id", nullable = false)
    private ProductVariant variant;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private SellUnit unit = SellUnit.PACK;

    @Column(nullable = false)
    private int qty;

    @Column(nullable = false)
    private int qtyKhay;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal unitPrice;

    /**
     * Giá vốn / khay tạm — snapshot lúc xuất kho (WAC TP). Null đến khi OUT.
     */
    @Column(name = "unit_cost", precision = 14, scale = 2)
    private BigDecimal unitCost;

    /** Giá vốn / khay chốt sau khóa sổ kỳ. */
    @Column(name = "final_unit_cost", precision = 14, scale = 2)
    private BigDecimal finalUnitCost;

    @Column(nullable = false, precision = 5, scale = 2)
    private BigDecimal discountPct = BigDecimal.ZERO;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal lineTotal;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PriceBasis priceBasis = PriceBasis.LIST;

    /**
     * SL (khay) còn thiếu chưa phân bổ — ghi khi tạo đơn từ yêu cầu đã khả thi
     * nhưng tồn hiện tại chưa đủ.
     */
    @Column(name = "outstanding_qty", nullable = false)
    private int outstandingQty;

    @Column(length = 200)
    private String note;
}
