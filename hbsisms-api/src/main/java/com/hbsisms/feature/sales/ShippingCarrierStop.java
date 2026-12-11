package com.hbsisms.feature.sales;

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
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

/** Điểm dừng cố định trên tuyến nhà xe (khách nhận hàng tại đây). */
@Entity
@Table(
        name = "shipping_carrier_stop",
        indexes = {@Index(name = "idx_carrier_stop_carrier", columnList = "carrier_id")})
@Getter
@Setter
@NoArgsConstructor
public class ShippingCarrierStop {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(lombok.AccessLevel.NONE)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "carrier_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private ShippingCarrier carrier;

    /** Tên điểm, vd. «Bến xe Niệm Nghĩa». */
    @Column(nullable = false, length = 160)
    private String name;

    /** Địa chỉ hiển thị cho sale / khách. */
    @Column(name = "address_text", nullable = false, length = 500)
    private String addressText;

    @Column(nullable = false, precision = 9, scale = 6)
    private BigDecimal latitude;

    @Column(nullable = false, precision = 9, scale = 6)
    private BigDecimal longitude;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;
}
