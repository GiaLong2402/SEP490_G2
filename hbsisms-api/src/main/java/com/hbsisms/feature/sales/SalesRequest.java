package com.hbsisms.feature.sales;

import com.hbsisms.feature.customer.Customer;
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
import jakarta.persistence.OrderBy;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Incoming B2B enquiry (phone / Zalo / web) before it becomes a quote or order. */
@Entity
@Table(name = "sales_request", indexes = @Index(name = "idx_request_status", columnList = "status"))
@Getter
@Setter
@NoArgsConstructor
public class SalesRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(lombok.AccessLevel.NONE)
    private Long id;

    @Column(nullable = false, unique = true, length = 30)
    private String code;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "customer_id")
    private Customer customer;

    /** Free-text name when the caller is not a known customer yet. */
    @Column(length = 200)
    private String customerName;

    /** SĐT khách vãng lai (null khi gắn customer_id). */
    @Column(length = 30)
    private String contactPhone;

    /** Địa chỉ liên hệ khách vãng lai (null khi gắn customer_id). */
    @Column(length = 500)
    private String contactAddress;

    /** Địa chỉ giao trong sổ khách (portal bulk) — dùng tính km / phí ship tham chiếu. */
    @Column(name = "ship_address_id")
    private Long shipAddressId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private SaleChannel channel;

    @Column(columnDefinition = "text")
    private String summary;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private RequestStatus status = RequestStatus.NEW;

    @Column(nullable = false)
    private Instant receivedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "handled_by")
    private AppUser handledBy;

    @Column(columnDefinition = "text")
    private String note;

    /**
     * Kết quả khả thi do Sales ghi: {@code true}=Có, {@code false}=Không, {@code null}=chưa đánh giá.
     */
    @Column
    private Boolean feasible;

    /** SL (khay) Sales xác nhận đáp ứng được. */
    @Column
    private Integer fulfillableQty;

    /** Phần thiếu (khay) so với nhu cầu khách. */
    @Column
    private Integer shortageQty;

    /** Ngày dự kiến có hàng / giao được phần còn thiếu. */
    @Column
    private LocalDate expectedDate;

    /** Lý do từ chối — bắt buộc khi {@link RequestStatus#REJECTED}. */
    @Column(columnDefinition = "text")
    private String rejectReason;

    /** Ngày khách cần nhận (portal /me create). */
    @Column
    private LocalDate neededDate;

    /** SL khay khách yêu cầu. */
    @Column
    private Integer requestedQty;

    /** SL khay còn hàng lúc gửi yêu cầu. */
    @Column
    private Integer availableQty;

    /** Mã đơn khi Sales chốt ORDERED — FE nút xem đơn / thanh toán. */
    @Column(length = 30)
    private String orderCode;

    @OneToMany(mappedBy = "request", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("sortOrder ASC, id ASC")
    @Setter(lombok.AccessLevel.NONE)
    private List<SalesRequestLine> lines = new ArrayList<>();

    public List<SalesRequestLine> getLines() {
        return List.copyOf(lines);
    }

    public void replaceLines(List<SalesRequestLine> next) {
        lines.clear();
        int order = 0;
        for (SalesRequestLine line : next) {
            line.setRequest(this);
            line.setSortOrder(order++);
            lines.add(line);
        }
    }

    @PrePersist
    void defaultReceivedAt() {
        if (receivedAt == null) {
            receivedAt = Instant.now();
        }
    }
}
