package com.hbsisms.feature.sales;

import com.hbsisms.feature.customer.CustomerAddress;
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
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.type.SqlTypes;

/** One delivery leg of an order (B2B orders can ship in several legs). Shipped quantities live in {@code items}. */
@Entity
@Table(name = "delivery", indexes = {
        @Index(name = "idx_delivery_order", columnList = "order_id")})
@Getter
@Setter
@NoArgsConstructor
public class Delivery {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(lombok.AccessLevel.NONE)
    private Long id;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(unique = true, length = 30)
    private String code;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private SalesOrder order;

    /** e.g. "Đợt 1/2" or "Trọn đơn". */
    @Column(length = 40)
    private String legLabel;

    private LocalDate scheduledDate;

    @Column(length = 40)
    private String timeWindow;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private FulfillmentMethod fulfillmentMethod = FulfillmentMethod.SHOP_DELIVERY;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "address_id")
    private CustomerAddress address;

    /** Snapshot người nhận trên phiếu giao. */
    @Column(name = "recipient_name", length = 160)
    private String recipientName;

    @Column(name = "recipient_phone", length = 20)
    private String recipientPhone;

    /** Snapshot địa chỉ lúc tạo chuyến (không đổi khi khách sửa sổ địa chỉ). */
    @Column(name = "address_text", length = 500)
    private String addressText;

    @Column(nullable = false)
    private boolean inRadius;

    @Column(precision = 6, scale = 2)
    private BigDecimal distanceKm;

    /** @deprecated Dùng {@link #shipperName}; giữ cột cũ cho dữ liệu lịch sử. */
    @Column(length = 120)
    private String carrier;

    @Enumerated(EnumType.STRING)
    @Column(name = "shipper_type", length = 20)
    private ShipperType shipperType;

    @Column(name = "shipper_name", length = 160)
    private String shipperName;

    /** Nhà xe chở chuyến này — dùng để chặn xóa nhà xe đã có chuyến (nullable — đơn NV / lịch sử cũ). */
    @Column(name = "carrier_id")
    private Long carrierId;

    /** Điểm dừng nhà xe đã chọn lúc bắt đầu gửi (nullable — đơn NV / lịch sử cũ). */
    @Column(name = "carrier_stop_id")
    private Long carrierStopId;

    /** SĐT nhà xe snapshot lúc bắt đầu gửi (từ danh bạ). */
    @Column(name = "carrier_phone", length = 20)
    private String carrierPhone;

    /** Tài xế chở chuyến này — chụp lại lúc bắt đầu gửi, không đổi khi sửa/xóa trong danh bạ. */
    @Column(name = "driver_name", length = 120)
    private String driverName;

    @Column(name = "driver_phone", length = 20)
    private String driverPhone;

    @Column(name = "driver_license_plate", length = 20)
    private String driverLicensePlate;

    @Column(name = "pickup_stop_name", length = 160)
    private String pickupStopName;

    @Column(name = "pickup_stop_address_text", length = 500)
    private String pickupStopAddressText;

    @Column(name = "pickup_stop_lat", precision = 9, scale = 6)
    private BigDecimal pickupStopLat;

    @Column(name = "pickup_stop_lng", precision = 9, scale = 6)
    private BigDecimal pickupStopLng;

    /** Khoảng cách khách → điểm dừng (km) lúc snapshot. */
    @Column(name = "pickup_stop_distance_km", precision = 8, scale = 2)
    private BigDecimal pickupStopDistanceKm;

    /** Chi phí giao thực tế (xăng / trả đơn vị vận chuyển) — nhập khi giao xong, không bắt buộc. */
    @Column(name = "actual_cost", precision = 14, scale = 2)
    private BigDecimal actualCost;

    @Enumerated(EnumType.STRING)
    @Column(name = "failure_reason", length = 40)
    private DeliveryFailureReason failureReason;

    /** Phí giao lại gắn chuyến mới (0 = miễn phí). */
    @Column(name = "redelivery_fee", precision = 14, scale = 2)
    private BigDecimal redeliveryFee;

    /** URL ảnh bằng chứng giao hàng (Cloudinary), bắt buộc khi xác nhận Đã giao. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "proof_image_urls")
    private List<String> proofImageUrls = new ArrayList<>();

    @JdbcTypeCode(SqlTypes.JSON)
    private List<DeliveryItem> items = new ArrayList<>();

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private DeliveryState state = DeliveryState.READY;

    /** Lúc bấm "Bắt đầu giao" (Chờ giao → Đang giao); lấy tại quầy không có bước này. */
    private Instant startedAt;

    private Instant deliveredAt;

    @Column(length = 255)
    private String note;

    public List<DeliveryItem> getItems() {
        return items == null ? List.of() : List.copyOf(items);
    }

    public void setItems(List<DeliveryItem> items) {
        this.items = items == null ? new ArrayList<>() : new ArrayList<>(items);
    }

    public List<String> getProofImageUrls() {
        return proofImageUrls == null ? List.of() : List.copyOf(proofImageUrls);
    }

    public void setProofImageUrls(List<String> proofImageUrls) {
        this.proofImageUrls = proofImageUrls == null ? new ArrayList<>() : new ArrayList<>(proofImageUrls);
    }
}
