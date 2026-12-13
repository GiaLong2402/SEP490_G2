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
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

/** Tài xế của một nhà xe. Chuyến giao chỉ chụp lại tên/SĐT/biển số nên xóa tài xế không ảnh hưởng đơn cũ. */
@Entity
@Table(
        name = "shipping_carrier_driver",
        indexes = {@Index(name = "idx_carrier_driver_carrier", columnList = "carrier_id")})
@Getter
@Setter
@NoArgsConstructor
public class ShippingCarrierDriver {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(lombok.AccessLevel.NONE)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "carrier_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private ShippingCarrier carrier;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(nullable = false, length = 20)
    private String phone;

    /** Biển số xe, vd. «15B-123.45» (không bắt buộc). */
    @Column(name = "license_plate", length = 20)
    private String licensePlate;
}
