package com.hbsisms.feature.costing;

import com.hbsisms.common.persistence.AuditableEntity;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Chi phí sản xuất gián tiếp gom theo tháng (yyyy-MM). */
@Entity
@Table(
        name = "production_overhead_month",
        uniqueConstraints =
                @UniqueConstraint(name = "uk_prod_overhead_ym", columnNames = "year_month"))
@Getter
@Setter
@NoArgsConstructor
public class ProductionOverheadMonth extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(lombok.AccessLevel.NONE)
    private Long id;

    /** Định dạng {@code yyyy-MM}. */
    @Column(name = "year_month", nullable = false, length = 7)
    private String yearMonth;

    @Column(length = 500)
    private String note;

    @OneToMany(mappedBy = "month", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id ASC")
    private List<ProductionOverheadLine> lines = new ArrayList<>();

    public void replaceLines(List<ProductionOverheadLine> next) {
        lines.clear();
        for (ProductionOverheadLine line : next) {
            line.setMonth(this);
            lines.add(line);
        }
    }
}
