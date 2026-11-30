package com.hbsisms.feature.inventory;

import com.hbsisms.feature.user.AppUser;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

/** Snapshot số đếm theo vòng — không ghi đè khi yêu cầu kiểm kê lại. */
@Entity
@Table(name = "stocktake_count_history")
@Getter
@Setter
@NoArgsConstructor
public class StocktakeCountHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(lombok.AccessLevel.NONE)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "stocktake_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private Stocktake stocktake;

    @Column(name = "round_no", nullable = false)
    private int roundNo;

    @Column(name = "line_id", nullable = false)
    private Long lineId;

    @Column(name = "system_qty", nullable = false)
    private int systemQty;

    @Column(name = "counted_qty", nullable = false)
    private int countedQty;

    @Column(name = "recorded_at", nullable = false)
    private Instant recordedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "recorded_by")
    private AppUser recordedBy;
}
