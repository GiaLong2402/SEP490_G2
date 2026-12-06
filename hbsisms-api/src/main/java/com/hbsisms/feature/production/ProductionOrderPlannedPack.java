package com.hbsisms.feature.production;

import com.hbsisms.feature.catalog.ProductVariant;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Quy cách khay đã khóa lúc kế hoạch (số khay vật lý). */
@Entity
@Table(name = "production_order_planned_pack")
@Getter
@Setter
@NoArgsConstructor
public class ProductionOrderPlannedPack {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(lombok.AccessLevel.NONE)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "production_order_id", nullable = false)
    private ProductionOrder productionOrder;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_variant_id", nullable = false)
    private ProductVariant variant;

    /** Số khay vật lý (không phải quy đổi 1 kg). */
    @Column(nullable = false, precision = 14, scale = 4)
    private BigDecimal qty;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;
}
