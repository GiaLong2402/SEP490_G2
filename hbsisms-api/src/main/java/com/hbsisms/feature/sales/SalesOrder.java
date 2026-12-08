package com.hbsisms.feature.sales;

import com.hbsisms.common.persistence.AuditableEntity;
import com.hbsisms.feature.customer.Customer;
import com.hbsisms.feature.customer.CustomerAddress;
import com.hbsisms.feature.payment.PaymentMethod;
import com.hbsisms.feature.payment.PaymentStatus;
import com.hbsisms.feature.user.AppUser;
import jakarta.persistence.CascadeType;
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
import jakarta.persistence.OneToMany;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.DynamicUpdate;

/**
 * Every order: counter retail, B2B, and online B2C ({@code orderType}).
 * {@code placedBy} is null when a B2C customer ordered by themselves.
 */
@Entity
@DynamicUpdate
@Table(name = "sales_order", indexes = {
        @Index(name = "idx_order_customer", columnList = "customer_id"),
        @Index(name = "idx_order_state", columnList = "state"),
        @Index(name = "idx_order_type", columnList = "order_type"),
        @Index(name = "idx_order_hold_expires", columnList = "hold_expires_at")})
@Getter
@Setter
@NoArgsConstructor
public class SalesOrder extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(lombok.AccessLevel.NONE)
    private Long id;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(nullable = false, unique = true, length = 30)
    private String code;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "customer_id")
    private Customer customer;

    /** Tên hiển thị khi khách vãng lai (customer null) hoặc snapshot tên lúc tạo. */
    @Column(name = "customer_name", length = 200)
    private String customerName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private OrderType orderType;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private SaleChannel channel;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "source_quote_id")
    private Quote sourceQuote;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PaymentMethod paymentMethod = PaymentMethod.CASH;

    @Column(nullable = false)
    private short paymentTermDays;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PaymentStatus paymentStatus = PaymentStatus.UNPAID;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AllocationStatus allocationStatus = AllocationStatus.NONE;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private FulfillmentMethod fulfillmentMethod = FulfillmentMethod.PICKUP;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "ship_address_id")
    private CustomerAddress shipAddress;

    /** Snapshot người nhận lúc đặt — không đổi khi khách sửa sổ địa chỉ. */
    @Column(name = "recipient_name", length = 160)
    private String recipientName;

    @Column(name = "recipient_phone", length = 20)
    private String recipientPhone;

    @Column(name = "ship_address_text", length = 500)
    private String shipAddressText;

    @Column(name = "ship_lat", precision = 9, scale = 6)
    private BigDecimal shipLat;

    @Column(name = "ship_lng", precision = 9, scale = 6)
    private BigDecimal shipLng;

    @Column(name = "distance_km", precision = 6, scale = 2)
    private BigDecimal distanceKm;

    /** true = đo tạm (chim bay) khi Goong Directions lỗi / chưa có. */
    @Column(name = "distance_estimated", nullable = false)
    private boolean distanceEstimated;

    /** Bên thực hiện giao được chốt lúc báo phí. */
    @Enumerated(EnumType.STRING)
    @Column(name = "delivery_handler", length = 20)
    private DeliveryFeeHandler deliveryHandler;

    @Column(name = "shipping_quote_sent_at")
    private Instant shippingQuoteSentAt;

    @Column(name = "shipping_quote_expires_at")
    private Instant shippingQuoteExpiresAt;

    @Column(name = "shipping_quote_version", nullable = false)
    private int shippingQuoteVersion;

    @Enumerated(EnumType.STRING)
    @Column(name = "shipping_fee_payer", nullable = false, length = 20)
    private ShippingFeePayer shippingFeePayer = ShippingFeePayer.CUSTOMER;

    /** Số phí cửa hàng chịu khi miễn phí ship (snapshot). */
    @Column(name = "shipping_fee_waived", nullable = false, precision = 14, scale = 2)
    private BigDecimal shippingFeeWaived = BigDecimal.ZERO;

    @Column(name = "shipping_fee_override_reason", length = 500)
    private String shippingFeeOverrideReason;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private OrderState state = OrderState.PENDING;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal subtotal = BigDecimal.ZERO;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal discountTotal = BigDecimal.ZERO;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal shippingFee = BigDecimal.ZERO;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal total = BigDecimal.ZERO;

    @Column(length = 40)
    private String voucherCode;

    /** B2B order pushing the customer over their credit limit — needs owner approval. */
    @Column(name = "is_over_limit", nullable = false)
    private boolean overLimit;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal overLimitAmount = BigDecimal.ZERO;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "approved_by")
    private AppUser approvedBy;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "placed_by")
    private AppUser placedBy;

    @Column(nullable = false)
    private Instant placedAt;

    /**
     * Hết hạn giữ hàng (đơn online chờ thanh toán, mặc định +15 phút).
     * {@code null} = không áp dụng (quầy / đã Paid / không hold).
     */
    @Column(name = "hold_expires_at")
    private Instant holdExpiresAt;

    /** Đơn đặt trước số lượng lớn — phải cọc trước khi SX / giữ hàng. */
    @Column(name = "is_preorder", nullable = false)
    private boolean preorder;

    /** Số tiền cọc yêu cầu (VND). 0 nếu không phải preorder. */
    @Column(name = "deposit_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal depositAmount = BigDecimal.ZERO;

    /** % cọc đã áp dụng khi tạo đơn (snapshot). */
    @Column(name = "deposit_percent", nullable = false, precision = 5, scale = 2)
    private BigDecimal depositPercent = BigDecimal.ZERO;

    /** Hạn trả cọc; quá hạn → hủy đơn đặt trước. */
    @Column(name = "deposit_due_at")
    private Instant depositDueAt;

    /**
     * Tổng đã thu SUCCESS (IN − REFUND). Đồng bộ khi ghi payment;
     * FE vẫn có thể tính lại từ danh sách payment.
     */
    @Column(name = "paid_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal paidAmount = BigDecimal.ZERO;

    @Column(columnDefinition = "text")
    private String note;

    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    @Setter(lombok.AccessLevel.NONE)
    private List<SalesOrderLine> lines = new ArrayList<>();

    public List<SalesOrderLine> getLines() {
        return List.copyOf(lines);
    }

    public void addLine(SalesOrderLine line) {
        line.setOrder(this);
        lines.add(line);
    }

    public void removeLine(SalesOrderLine line) {
        lines.remove(line);
        line.setOrder(null);
    }

    public void clearLines() {
        for (SalesOrderLine line : new ArrayList<>(lines)) {
            removeLine(line);
        }
    }

    @PrePersist
    void defaultPlacedAt() {
        if (placedAt == null) {
            placedAt = Instant.now();
        }
    }
}
