package com.hbsisms.feature.system;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.common.text.Strings;
import com.hbsisms.feature.inventory.MinShelfLife;
import com.hbsisms.feature.inventory.QtyTolerance;
import com.hbsisms.feature.inventory.RawReceiptRules;
import com.hbsisms.feature.system.dto.AppConfigResponse;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class AppConfigService {

    public static final String LOW_STOCK_THRESHOLD = "low_stock_threshold";
    public static final String EXPIRY_WARNING_DAYS = "expiry_warning_days";
    /**
     * Mọi kênh bán (web, quầy, Sales) chỉ giữ/giao lô còn ít nhất số ngày HSD này (tính tới ngày giao).
     * Tên key giữ "online_" vì đã seed sẵn trong DB.
     */
    public static final String ONLINE_MIN_SHELF_LIFE_DAYS = "online_min_shelf_life_days";
    public static final String PAYMENT_HOLD_MINUTES = "payment_hold_minutes";
    public static final String SHIPPING_FEE_DELIVERY = "shipping_fee_delivery";
    /** Miễn phí ship khi khoảng cách ≤ mức này (km). */
    public static final String FREE_SHIP_MAX_KM = "free_ship_max_km";
    /** Miễn phí ship khi tạm tính ≥ mức này (VND), trong bán kính free_ship_max_km. */
    public static final String FREE_SHIP_THRESHOLD = "free_ship_threshold";
    /**
     * Miễn phí ship luôn khi khoảng cách ≤ mức này (km), không cần ngưỡng tạm tính.
     * 0 = tắt.
     */
    public static final String ALWAYS_FREE_SHIP_MAX_KM = "always_free_ship_max_km";
    /** Ngưỡng km gửi nhà xe (gợi ý / notice); mặc định 30. */
    public static final String BUS_HANDOFF_KM = "bus_handoff_km";
    /** Câu báo khách khi gửi nhà xe (trả cước thẳng). */
    public static final String BUS_FEE_NOTICE = "bus_fee_notice";
    /** Km tối đa cho giao tận nơi; trống = không giới hạn. */
    public static final String MAX_DELIVERY_KM = "max_delivery_km";
    public static final String ORDER_DISCOUNT_APPROVE_PCT = "order_discount_approve_pct";
    public static final String SALES_UNPAID_HOLD_HOURS = "sales_unpaid_hold_hours";
    public static final String SALES_HOLD_WARN_MINUTES = "sales_hold_warn_minutes";
    /**
     * Số giờ (từ lúc giao thành công) nút «Hoàn hàng» còn hiện trên trang chi tiết đơn. 0 = luôn hiện.
     * Chỉ ẩn nút — tạo phiếu hoàn ở màn Hoàn hàng không bị giới hạn thời gian.
     */
    public static final String QUICK_RETURN_WINDOW_HOURS = "quick_return_window_hours";
    /** Thông tin cửa hàng — hiện ở trang thanh toán, đơn nhận tại quầy, biên lai. */
    public static final String STORE_NAME = "store_name";
    public static final String STORE_ADDRESS = "store_address";
    public static final String STORE_PHONE = "store_phone";
    public static final String STORE_OPENING_HOURS = "store_opening_hours";
    /** % markup trên giá vốn để gợi ý giá bán (Inter 1 dòng 53). */
    public static final String SELL_PRICE_MARKUP_PERCENT = "sell_price_markup_percent";

    /** Ngưỡng đơn số lượng lớn — cọc đặt hàng (DEP-01). */
    public static final String LARGE_ORDER_QTY_THRESHOLD = "large_order_qty_threshold";
    public static final String LARGE_ORDER_VALUE_THRESHOLD = "large_order_value_threshold";
    public static final String DEPOSIT_PERCENT = "deposit_percent";
    public static final String DEPOSIT_PERCENT_MIN = "deposit_percent_min";
    public static final String DEPOSIT_PERCENT_MAX = "deposit_percent_max";
    public static final String DEPOSIT_PAYMENT_HOURS = "deposit_payment_hours";
    /** Số ngày khách được tất toán đơn đặt trước kể từ khi hàng sẵn sàng; quá hạn → tự hủy, giữ cọc. 0 = tắt. */
    public static final String SETTLEMENT_PAYMENT_DAYS = "settlement_payment_days";
    /** % hoàn mặc định khi nhận về sau giao thất bại (NV giao) — trên tiền hàng. */
    public static final String DELIVERY_FAIL_REFUND_PERCENT = "delivery_fail_refund_percent";
    /** Danh sách mức % hoàn (phẩy), vd. 50,70,100. */
    public static final String DELIVERY_FAIL_REFUND_PERCENT_OPTIONS = "delivery_fail_refund_percent_options";

    public static final int DEFAULT_LOW_STOCK_THRESHOLD = 50;
    public static final int DEFAULT_EXPIRY_WARNING_DAYS = 5;
    public static final int DEFAULT_ONLINE_MIN_SHELF_LIFE_DAYS = 15;
    public static final int DEFAULT_PAYMENT_HOLD_MINUTES = 15;
    public static final int DEFAULT_SHIPPING_FEE_DELIVERY = 20000;
    public static final int DEFAULT_FREE_SHIP_MAX_KM = 8;
    public static final int DEFAULT_FREE_SHIP_THRESHOLD = 500_000;
    public static final int DEFAULT_ALWAYS_FREE_SHIP_MAX_KM = 3;
    public static final int DEFAULT_BUS_HANDOFF_KM = 30;
    public static final String DEFAULT_BUS_FEE_NOTICE =
            "Thường khoảng 40.000 – 70.000đ, bạn trả trực tiếp cho nhà xe khi nhận hàng.";
    public static final String DEFAULT_MAX_DELIVERY_KM = "150";
    public static final String PAYMENT_GRACE_MINUTES = "payment_grace_minutes";
    public static final int DEFAULT_PAYMENT_GRACE_MINUTES = 2;
    public static final int DEFAULT_ORDER_DISCOUNT_APPROVE_PCT = 5;
    public static final int DEFAULT_SALES_UNPAID_HOLD_HOURS = 24;
    public static final int DEFAULT_SALES_HOLD_WARN_MINUTES = 60;
    public static final int DEFAULT_QUICK_RETURN_WINDOW_HOURS = 24;
    public static final String DEFAULT_STORE_NAME = "Hải sản Hòa Bình";
    public static final String DEFAULT_STORE_ADDRESS = "Hải Phòng";
    public static final String DEFAULT_STORE_PHONE = "";
    public static final String DEFAULT_STORE_OPENING_HOURS = "7:00 – 20:00 hằng ngày";
    public static final int DEFAULT_SELL_PRICE_MARKUP_PERCENT = 30;
    /** SL khay mỗi dòng ≥ mức này → đặt trước có cọc (0 = tắt theo khay). */
    public static final int DEFAULT_LARGE_ORDER_QTY_THRESHOLD = 50;
    /** Tổng đơn (VND) ≥ mức này → đặt trước có cọc (0 = tắt theo giá trị). */
    public static final int DEFAULT_LARGE_ORDER_VALUE_THRESHOLD = 5_000_000;
    public static final int DEFAULT_DEPOSIT_PERCENT = 30;
    public static final int DEFAULT_DEPOSIT_PERCENT_MIN = 20;
    public static final int DEFAULT_DEPOSIT_PERCENT_MAX = 50;
    public static final int DEFAULT_DEPOSIT_PAYMENT_HOURS = 24;
    public static final int DEFAULT_SETTLEMENT_PAYMENT_DAYS = 3;
    public static final int DEFAULT_DELIVERY_FAIL_REFUND_PERCENT = 70;
    public static final String DEFAULT_DELIVERY_FAIL_REFUND_PERCENT_OPTIONS = "50,70,100";

    /** Mức lệch số lượng cho phép (%) khi nhập kho nguyên liệu, theo nhóm hàng; mức ban đầu ở {@link QtyTolerance#DEFAULT}. */
    public static final String RAW_RECEIPT_TOLERANCE_COLD = "raw_receipt_tolerance_cold_percent";
    public static final String RAW_RECEIPT_TOLERANCE_SPICE = "raw_receipt_tolerance_spice_percent";
    public static final String RAW_RECEIPT_TOLERANCE_TRAY = "raw_receipt_tolerance_tray_percent";
    public static final String RAW_RECEIPT_TOLERANCE_BAG = "raw_receipt_tolerance_bag_percent";
    private static final int MAX_RAW_RECEIPT_TOLERANCE = 10;
    /** Số ngày nhà cung cấp được giao trễ so với ngày hẹn; trễ hơn thì cần hủy phiếu. */
    public static final String RAW_RECEIPT_MAX_LATE_DAYS = "raw_receipt_max_late_days";
    public static final int DEFAULT_RAW_RECEIPT_MAX_LATE_DAYS = 2;
    private static final int LIMIT_RAW_RECEIPT_MAX_LATE_DAYS = 30;
    /** Số ngày hạn sử dụng tối thiểu phải còn lúc hàng về, theo nhóm hàng; mức ban đầu ở {@link MinShelfLife#DEFAULT}. */
    public static final String RAW_RECEIPT_MIN_SHELF_LIFE_COLD = "raw_receipt_min_shelf_life_cold_days";
    public static final String RAW_RECEIPT_MIN_SHELF_LIFE_SPICE = "raw_receipt_min_shelf_life_spice_days";
    private static final int LIMIT_RAW_RECEIPT_MIN_SHELF_LIFE = 365;
    private static final Set<String> RAW_RECEIPT_MIN_SHELF_LIFE_KEYS =
            Set.of(RAW_RECEIPT_MIN_SHELF_LIFE_COLD, RAW_RECEIPT_MIN_SHELF_LIFE_SPICE);
    private static final Set<String> RAW_RECEIPT_TOLERANCE_KEYS = Set.of(
            RAW_RECEIPT_TOLERANCE_COLD,
            RAW_RECEIPT_TOLERANCE_SPICE,
            RAW_RECEIPT_TOLERANCE_TRAY,
            RAW_RECEIPT_TOLERANCE_BAG);

    private final AppConfigRepository appConfigRepository;
    private final UserRepository userRepository;
    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper;
    private final AppConfigInventorySeeder appConfigInventorySeeder;

    public AppConfigService(
            AppConfigRepository appConfigRepository,
            UserRepository userRepository,
            AuditLogService auditLogService,
            ObjectMapper objectMapper,
            AppConfigInventorySeeder appConfigInventorySeeder) {
        this.appConfigRepository = appConfigRepository;
        this.userRepository = userRepository;
        this.auditLogService = auditLogService;
        this.objectMapper = objectMapper;
        this.appConfigInventorySeeder = appConfigInventorySeeder;
    }

    /** Mức lệch số lượng cho phép đang cấu hình. */
    public QtyTolerance rawReceiptTolerance() {
        return new QtyTolerance(
                getInt(RAW_RECEIPT_TOLERANCE_COLD, QtyTolerance.DEFAULT.cold()),
                getInt(RAW_RECEIPT_TOLERANCE_SPICE, QtyTolerance.DEFAULT.spice()),
                getInt(RAW_RECEIPT_TOLERANCE_TRAY, QtyTolerance.DEFAULT.tray()),
                getInt(RAW_RECEIPT_TOLERANCE_BAG, QtyTolerance.DEFAULT.bag()));
    }

    public int rawReceiptMaxLateDays() {
        return Math.max(0, getInt(RAW_RECEIPT_MAX_LATE_DAYS, DEFAULT_RAW_RECEIPT_MAX_LATE_DAYS));
    }

    /** Số ngày hạn sử dụng tối thiểu lúc hàng về đang cấu hình. */
    public MinShelfLife rawReceiptMinShelfLife() {
        return new MinShelfLife(
                getInt(RAW_RECEIPT_MIN_SHELF_LIFE_COLD, MinShelfLife.DEFAULT.cold()),
                getInt(RAW_RECEIPT_MIN_SHELF_LIFE_SPICE, MinShelfLife.DEFAULT.spice()));
    }

    public RawReceiptRules rawReceiptRules() {
        return new RawReceiptRules(rawReceiptTolerance(), rawReceiptMaxLateDays(), rawReceiptMinShelfLife());
    }

    /** Danh sách cấu hình cho màn Admin — seed key thiếu trước khi trả về. */
    public List<AppConfigResponse> listAll() {
        appConfigInventorySeeder.ensureAll();
        return appConfigRepository.findAllByOrderByKeyAsc().stream().map(this::toResponse).toList();
    }

    /** Cập nhật giá trị khóa đã có — không tạo khóa mới. */
    @Transactional
    public void update(String key, String rawValue, Long actorId) {
        String configKey = Strings.trimToNull(key);
        if (configKey == null) {
            throw ApiException.badRequest("Thiếu khóa cấu hình");
        }
        AppConfig row = appConfigRepository
                .findById(configKey)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy cấu hình"));
        String normalized = normalizeValue(row.getValueType(), rawValue);
        if (RAW_RECEIPT_TOLERANCE_KEYS.contains(configKey)
                && new BigDecimal(normalized).compareTo(BigDecimal.valueOf(MAX_RAW_RECEIPT_TOLERANCE)) > 0) {
            throw ApiException.badRequest("Mức lệch cho phép phải từ 0 đến " + MAX_RAW_RECEIPT_TOLERANCE + "%");
        }
        if (RAW_RECEIPT_MAX_LATE_DAYS.equals(configKey)
                && new BigDecimal(normalized).compareTo(BigDecimal.valueOf(LIMIT_RAW_RECEIPT_MAX_LATE_DAYS)) > 0) {
            throw ApiException.badRequest("Số ngày được trễ phải từ 0 đến " + LIMIT_RAW_RECEIPT_MAX_LATE_DAYS);
        }
        if (RAW_RECEIPT_MIN_SHELF_LIFE_KEYS.contains(configKey)
                && new BigDecimal(normalized).compareTo(BigDecimal.valueOf(LIMIT_RAW_RECEIPT_MIN_SHELF_LIFE)) > 0) {
            throw ApiException.badRequest("Hạn dùng tối thiểu phải từ 0 đến " + LIMIT_RAW_RECEIPT_MIN_SHELF_LIFE + " ngày");
        }
        row.setValue(normalized);
        if (actorId != null) {
            AppUser actor = userRepository.findById(actorId).orElse(null);
            row.setUpdatedBy(actor);
        }
        appConfigRepository.save(row);

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("key", row.getKey());
        detail.put("value", row.getValue());
        auditLogService.record(actorId, "update", "app_config", null, detail);
    }

    private String normalizeValue(String valueType, String rawValue) {
        if (rawValue == null) {
            throw ApiException.badRequest("Giá trị là bắt buộc");
        }
        String type = valueType == null ? "string" : valueType.toLowerCase(Locale.ROOT);
        String trimmed = rawValue.trim();
        return switch (type) {
            case "int" -> {
                if (!trimmed.matches("\\d+")) {
                    throw ApiException.badRequest("Giá trị phải là số nguyên không âm");
                }
                yield trimmed;
            }
            case "bool" -> {
                String lower = trimmed.toLowerCase(Locale.ROOT);
                if (!lower.equals("true") && !lower.equals("false") && !lower.equals("1") && !lower.equals("0")) {
                    throw ApiException.badRequest("Giá trị phải là true/false");
                }
                yield lower.equals("1") || lower.equals("true") ? "true" : "false";
            }
            case "json" -> {
                try {
                    objectMapper.readTree(trimmed.isEmpty() ? "null" : trimmed);
                } catch (Exception ex) {
                    throw ApiException.badRequest("Giá trị JSON không hợp lệ");
                }
                yield trimmed;
            }
            default -> trimmed;
        };
    }

    private AppConfigResponse toResponse(AppConfig row) {
        Long updatedById = row.getUpdatedBy() == null ? null : row.getUpdatedBy().getId();
        return new AppConfigResponse(
                row.getKey(),
                row.getValue(),
                row.getValueType(),
                row.getDescription(),
                updatedById,
                row.getUpdatedAt());
    }

    public int lowStockThreshold() {
        return getInt(LOW_STOCK_THRESHOLD, DEFAULT_LOW_STOCK_THRESHOLD);
    }

    public int expiryWarningDays() {
        return getInt(EXPIRY_WARNING_DAYS, DEFAULT_EXPIRY_WARNING_DAYS);
    }

    /** Số ngày HSD tối thiểu còn lại khi bán / giao, mọi kênh (mặc định 15). */
    public int onlineMinShelfLifeDays() {
        return Math.max(0, getInt(ONLINE_MIN_SHELF_LIFE_DAYS, DEFAULT_ONLINE_MIN_SHELF_LIFE_DAYS));
    }

    /** Phút giữ hàng cho đơn online chưa thanh toán (mặc định 15). */
    public int paymentHoldMinutes() {
        return getInt(PAYMENT_HOLD_MINUTES, DEFAULT_PAYMENT_HOLD_MINUTES);
    }

    /**
     * Phút ân hạn sau {@code holdExpiresAt} (mặc định 2): link PayOS còn nhận tiền và job chưa hủy đơn,
     * để khách quét QR sát giờ (web che QR khi còn 10 giây) vẫn kịp chuyển khoản.
     */
    public int paymentGraceMinutes() {
        return Math.max(0, getInt(PAYMENT_GRACE_MINUTES, DEFAULT_PAYMENT_GRACE_MINUTES));
    }

    /**
     * Phí giao flat cũ (fallback khi chưa có {@code delivery_fee_rule}).
     * Ưu tiên bảng bậc km qua {@code ShippingFeeService}.
     */
    public int shippingFeeDelivery() {
        return Math.max(0, getInt(SHIPPING_FEE_DELIVERY, DEFAULT_SHIPPING_FEE_DELIVERY));
    }

    /** Km tối đa để xét miễn phí ship (mặc định 8). */
    public int freeShipMaxKm() {
        return Math.max(0, getInt(FREE_SHIP_MAX_KM, DEFAULT_FREE_SHIP_MAX_KM));
    }

    /** Ngưỡng tạm tính (VND) để miễn phí ship trong free_ship_max_km (mặc định 500.000). */
    public int freeShipThreshold() {
        return Math.max(0, getInt(FREE_SHIP_THRESHOLD, DEFAULT_FREE_SHIP_THRESHOLD));
    }

    /**
     * Km tối đa để miễn phí ship luôn (không cần đủ ngưỡng tạm tính). Mặc định 3; 0 = tắt.
     */
    public int alwaysFreeShipMaxKm() {
        return Math.max(0, getInt(ALWAYS_FREE_SHIP_MAX_KM, DEFAULT_ALWAYS_FREE_SHIP_MAX_KM));
    }

    /** Ngưỡng km gửi nhà xe (mặc định 30). */
    public int busHandoffKm() {
        return Math.max(0, getInt(BUS_HANDOFF_KM, DEFAULT_BUS_HANDOFF_KM));
    }

    /** % hoàn mặc định (tiền hàng) khi nhận về sau giao fail — NV giao (1–100, mặc định 70). */
    public int deliveryFailRefundPercent() {
        int pct = getInt(DELIVERY_FAIL_REFUND_PERCENT, DEFAULT_DELIVERY_FAIL_REFUND_PERCENT);
        return Math.min(100, Math.max(1, pct));
    }

    /** Các mức % hoàn cho UI chọn (đã lọc 1–100, sắp tăng dần). */
    public List<Integer> deliveryFailRefundPercentOptions() {
        String raw = appConfigRepository
                .findById(DELIVERY_FAIL_REFUND_PERCENT_OPTIONS)
                .map(AppConfig::getValue)
                .map(Strings::trimToNull)
                .orElse(DEFAULT_DELIVERY_FAIL_REFUND_PERCENT_OPTIONS);
        LinkedHashSet<Integer> set = new LinkedHashSet<>();
        for (String part : raw.split(",")) {
            String p = part.trim();
            if (p.isEmpty()) {
                continue;
            }
            try {
                int n = Integer.parseInt(p);
                if (n >= 1 && n <= 100) {
                    set.add(n);
                }
            } catch (NumberFormatException ignored) {
                // skip
            }
        }
        if (set.isEmpty()) {
            set.add(DEFAULT_DELIVERY_FAIL_REFUND_PERCENT);
        }
        int def = deliveryFailRefundPercent();
        set.add(def);
        return set.stream().sorted().toList();
    }

    public String storeName() {
        return stringOr(STORE_NAME, DEFAULT_STORE_NAME);
    }

    public String storeAddress() {
        return stringOr(STORE_ADDRESS, DEFAULT_STORE_ADDRESS);
    }

    /** Admin để trống = chưa có số (trả {@code null}). */
    public String storePhone() {
        return optionalString(STORE_PHONE, DEFAULT_STORE_PHONE);
    }

    /** Admin để trống = không hiển thị giờ mở cửa (trả {@code null}). */
    public String storeOpeningHours() {
        return optionalString(STORE_OPENING_HOURS, DEFAULT_STORE_OPENING_HOURS);
    }

    /** Có dòng cấu hình thì dùng đúng giá trị (kể cả trống → null); chưa có dòng → mặc định. */
    private String optionalString(String key, String defaultValue) {
        return appConfigRepository
                .findById(key)
                .map(row -> Strings.trimToNull(row.getValue()))
                .orElseGet(() -> Strings.trimToNull(defaultValue));
    }

    private String stringOr(String key, String defaultValue) {
        return appConfigRepository
                .findById(key)
                .map(AppConfig::getValue)
                .map(Strings::trimToNull)
                .orElse(defaultValue);
    }

    /** Câu báo cước nhà xe cho khách. */
    public String busFeeNotice() {
        return appConfigRepository
                .findById(BUS_FEE_NOTICE)
                .map(AppConfig::getValue)
                .map(Strings::trimToNull)
                .orElse(DEFAULT_BUS_FEE_NOTICE);
    }

    /**
     * Km tối đa cho giao tận nơi. Empty / không parse được → không giới hạn.
     */
    public Integer maxDeliveryKmOrNull() {
        return appConfigRepository
                .findById(MAX_DELIVERY_KM)
                .map(AppConfig::getValue)
                .map(Strings::trimToNull)
                .map(v -> {
                    try {
                        int n = Integer.parseInt(v);
                        return n > 0 ? n : null;
                    } catch (NumberFormatException ex) {
                        return null;
                    }
                })
                .orElse(null);
    }

    /** % giảm giá trên tạm tính vượt ngưỡng → cần Chủ duyệt (mặc định 5). */
    public int orderDiscountApprovePct() {
        return Math.max(0, getInt(ORDER_DISCOUNT_APPROVE_PCT, DEFAULT_ORDER_DISCOUNT_APPROVE_PCT));
    }

    /**
     * Số giờ giữ hàng đơn Sales chưa thanh toán (mặc định 24) — chỉ đơn không dùng PayOS QR
     * (vd. quầy tiền mặt / CK tay). Đơn PayOS dùng {@link #paymentHoldMinutes()}.
     */
    public int salesUnpaidHoldHours() {
        return Math.max(1, getInt(SALES_UNPAID_HOLD_HOURS, DEFAULT_SALES_UNPAID_HOLD_HOURS));
    }

    /** Số giờ nút «Hoàn hàng» trên đơn còn hiện sau khi giao (mặc định 24; 0 = luôn hiện). */
    public int quickReturnWindowHours() {
        return Math.max(0, getInt(QUICK_RETURN_WINDOW_HOURS, DEFAULT_QUICK_RETURN_WINDOW_HOURS));
    }

    /** Báo Sales trước khi hết hạn giữ (phút, mặc định 60). */
    public int salesHoldWarnMinutes() {
        return Math.max(0, getInt(SALES_HOLD_WARN_MINUTES, DEFAULT_SALES_HOLD_WARN_MINUTES));
    }

    /**
     * % lời trên giá vốn để tính giá bán (mặc định 30). Task 59: gợi ý / Áp dụng trên màn SP.
     * Công thức: {@code listPrice = round_1000(unitCost × (1 + markup/100))}.
     */
    public int sellPriceMarkupPercent() {
        return Math.max(0, getInt(SELL_PRICE_MARKUP_PERCENT, DEFAULT_SELL_PRICE_MARKUP_PERCENT));
    }

    public int largeOrderQtyThreshold() {
        return Math.max(0, getInt(LARGE_ORDER_QTY_THRESHOLD, DEFAULT_LARGE_ORDER_QTY_THRESHOLD));
    }

    public int largeOrderValueThreshold() {
        return Math.max(0, getInt(LARGE_ORDER_VALUE_THRESHOLD, DEFAULT_LARGE_ORDER_VALUE_THRESHOLD));
    }

    public int depositPercent() {
        return Math.max(0, getInt(DEPOSIT_PERCENT, DEFAULT_DEPOSIT_PERCENT));
    }

    public int depositPercentMin() {
        return Math.max(0, getInt(DEPOSIT_PERCENT_MIN, DEFAULT_DEPOSIT_PERCENT_MIN));
    }

    public int depositPercentMax() {
        return Math.max(depositPercentMin(), getInt(DEPOSIT_PERCENT_MAX, DEFAULT_DEPOSIT_PERCENT_MAX));
    }

    public int depositPaymentHours() {
        return Math.max(1, getInt(DEPOSIT_PAYMENT_HOURS, DEFAULT_DEPOSIT_PAYMENT_HOURS));
    }

    /** Hạn tất toán đơn đặt trước (ngày, mặc định 3); 0 = không tự hủy. */
    public int settlementPaymentDays() {
        return Math.max(0, getInt(SETTLEMENT_PAYMENT_DAYS, DEFAULT_SETTLEMENT_PAYMENT_DAYS));
    }

    private static final BigDecimal THOUSAND = BigDecimal.valueOf(1000);

    /**
     * Giá bán từ giá vốn/khay (chuẩn 1 kg): × (1 + markup%) rồi làm tròn HALF_UP về bội số 1.000 ₫.
     */
    public BigDecimal sellPriceFromUnitCost(BigDecimal unitCost) {
        return sellPriceFromUnitCost(unitCost, sellPriceMarkupPercent());
    }

    /** Task 59 — dùng % lời theo SP/danh mục (hoặc cấu hình chung). */
    public BigDecimal sellPriceFromUnitCost(BigDecimal unitCost, int markupPercent) {
        if (unitCost == null || unitCost.signum() <= 0) {
            return null;
        }
        int pct = Math.max(0, markupPercent);
        BigDecimal cost = unitCost.setScale(0, RoundingMode.HALF_UP);
        BigDecimal factor = BigDecimal.ONE.add(BigDecimal.valueOf(pct).movePointLeft(2));
        BigDecimal raw = cost.multiply(factor);
        return roundToThousand(raw);
    }

    /** Nửa giá khay 1 kg → giá khay 0,5 kg (làm tròn 1.000 ₫). */
    public BigDecimal halfKgSellPrice(BigDecimal oneKgSellPrice) {
        if (oneKgSellPrice == null || oneKgSellPrice.signum() <= 0) {
            return null;
        }
        return roundToThousand(oneKgSellPrice.divide(BigDecimal.valueOf(2), 0, RoundingMode.HALF_UP));
    }

    public static BigDecimal roundToThousand(BigDecimal amount) {
        if (amount == null) {
            return null;
        }
        return amount.divide(THOUSAND, 0, RoundingMode.HALF_UP).multiply(THOUSAND);
    }

    public int getInt(String key, int defaultValue) {
        return appConfigRepository
                .findById(key)
                .map(AppConfig::getValue)
                .map(Strings::trimToNull)
                .map(v -> {
                    try {
                        return Integer.parseInt(v);
                    } catch (NumberFormatException ex) {
                        return null;
                    }
                })
                .orElse(defaultValue);
    }
}
