package com.hbsisms.feature.sales;

import com.hbsisms.feature.customer.Customer;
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
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Customer return; returned goods are listed in {@code items}. */
@Entity
@Table(name = "sales_return")
@Getter
@Setter
@NoArgsConstructor
public class SalesReturn {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(lombok.AccessLevel.NONE)
    private Long id;

    @Column(nullable = false, unique = true, length = 30)
    private String code;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "order_id")
    private SalesOrder order;

    /** Đợt giao thất bại khi phiếu là nhận hàng về (null = khách trả sau khi nhận). */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "delivery_id")
    private Delivery delivery;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "customer_id")
    private Customer customer;

    @Column(length = 255)
    private String reason;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal amount = BigDecimal.ZERO;

    @JdbcTypeCode(SqlTypes.JSON)
    private List<ReturnItem> items = new ArrayList<>();

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ReturnStatus status = ReturnStatus.PENDING;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by")
    private AppUser createdBy;

    /** NV kho / người xác nhận đã nhận & kiểm hàng (task Inter 3 #30). */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "inspected_by")
    private AppUser inspectedBy;

    private Instant inspectedAt;

    /** URL ảnh bill chuyển khoản hoàn tiền (Cloudinary — minh chứng). */
    @Column(name = "refund_proof_url", length = 1000)
    private String refundProofUrl;

    /** Số tiền đã hoàn thực tế (có thể &lt; {@link #amount} giá trị hàng nhận về). */
    @Column(name = "refunded_amount", precision = 14, scale = 2)
    private BigDecimal refundedAmount;

    /** Ghi chú khi Chủ chỉnh số hoàn lệch mức mặc định. */
    @Column(name = "refund_note", length = 500)
    private String refundNote;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    public List<ReturnItem> getItems() {
        return items == null ? List.of() : List.copyOf(items);
    }

    public void setItems(List<ReturnItem> items) {
        this.items = items == null ? new ArrayList<>() : new ArrayList<>(items);
    }
}
