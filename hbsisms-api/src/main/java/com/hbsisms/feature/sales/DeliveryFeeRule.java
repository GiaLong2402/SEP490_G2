package com.hbsisms.feature.sales;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Bậc phí giao theo khoảng cách (km). {@code toKm} null = không giới hạn trên. */
@Entity
@Table(name = "delivery_fee_rule")
@Getter
@Setter
@NoArgsConstructor
public class DeliveryFeeRule {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(lombok.AccessLevel.NONE)
    private Long id;

    @Column(name = "from_km", nullable = false, precision = 8, scale = 2)
    private BigDecimal fromKm;

    /** Null = bậc mở (ví dụ &gt; 30 km). */
    @Column(name = "to_km", precision = 8, scale = 2)
    private BigDecimal toKm;

    /**
     * Phí theo bậc (VND). Bậc shop = phí cửa hàng thu trên đơn; bậc nhà xe = cước tham chiếu
     * (khách trả ngoài, web không thu — dùng qua quote {@code feeBeforeWaiver}).
     */
    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal fee = BigDecimal.ZERO;

    /** Phí cộng thêm mỗi km vượt ngưỡng bậc mở (toKm null). Không dùng cho bậc nhà xe. */
    @Column(name = "per_km_over", nullable = false, precision = 14, scale = 2)
    private BigDecimal perKmOver = BigDecimal.ZERO;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private DeliveryFeeHandler handler = DeliveryFeeHandler.SHOP;

    /**
     * true = khách trả cước thẳng nhà xe / đơn vị ngoài; cửa hàng không thu phí giao trên đơn.
     */
    @Column(name = "customer_pays_carrier", nullable = false)
    private boolean customerPaysCarrier = false;

    @Column(length = 500)
    private String note;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;
}
