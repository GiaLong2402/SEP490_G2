package com.hbsisms.feature.sales;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.customer.AddressDistances;
import com.hbsisms.feature.customer.CustomerAddress;
import com.hbsisms.feature.customer.CustomerAddressRepository;
import com.hbsisms.feature.goong.DistanceResult;
import com.hbsisms.feature.goong.GeoPoint;
import com.hbsisms.feature.goong.GoongGeocodeService;
import com.hbsisms.feature.sales.dto.ShippingQuoteResponse;
import com.hbsisms.feature.system.AppConfigService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Tính phí giao theo bậc km + miễn phí cấu hình. Ưu tiên quãng đường Goong; lỗi → chim bay.
 */
@Service
@Transactional(readOnly = true)
public class ShippingFeeService {

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

    /** Hint checkout: web chỉ thu tiền hàng; cước nhà xe trả ngoài. */
    static final String BUS_PAY_OUTSIDE_NOTICE =
            "Bạn chỉ thanh toán tiền hàng trên web, cước nhà xe thanh toán trực tiếp khi nhận hàng.";

    private final DeliveryFeeRuleRepository feeRuleRepository;
    private final CustomerAddressRepository customerAddressRepository;
    private final AppConfigService appConfigService;
    private final GoongGeocodeService goongGeocodeService;

    public ShippingFeeService(
            DeliveryFeeRuleRepository feeRuleRepository,
            CustomerAddressRepository customerAddressRepository,
            AppConfigService appConfigService,
            GoongGeocodeService goongGeocodeService) {
        this.feeRuleRepository = feeRuleRepository;
        this.customerAddressRepository = customerAddressRepository;
        this.appConfigService = appConfigService;
        this.goongGeocodeService = goongGeocodeService;
    }

    public ShippingQuoteResponse quoteForAddress(Long addressId, BigDecimal subtotal) {
        if (addressId == null) {
            throw ApiException.badRequest("Thiếu địa chỉ giao hàng");
        }
        CustomerAddress address = customerAddressRepository
                .findById(addressId)
                .orElseThrow(() -> ApiException.badRequest("Không tìm thấy địa chỉ giao hàng"));
        return quoteForAddress(address, subtotal);
    }

    /**
     * Báo giá theo địa chỉ khách — dùng chung cho xem phí (checkout / form NV) và lúc đặt đơn,
     * nên phí lúc xem = phí lúc đặt. Km theo {@link AddressDistances}: đường đi Goong → chim bay.
     */
    public ShippingQuoteResponse quoteForAddress(CustomerAddress address, BigDecimal subtotal) {
        DistanceResult dist = resolveAddressDistance(address);
        ShippingQuoteResponse quote = dist == null
                ? quote(null, true, moneyOrZero(subtotal))
                : quote(dist.distanceKm(), dist.estimated(), moneyOrZero(subtotal));
        return address == null ? quote : quote.withAddress(address.getId(), formatAddressText(address), null);
    }

    /** Km chuẩn của địa chỉ khách (đường đi Goong → chim bay). */
    public DistanceResult resolveAddressDistance(CustomerAddress address) {
        return AddressDistances.resolve(address, goongGeocodeService);
    }

    /**
     * Phí ship tham chiếu theo địa chỉ gắn yêu cầu (portal) — hoặc khớp text địa chỉ / địa chỉ mặc định.
     * Trả {@code null} nếu không suy ra được địa chỉ. Kết quả ghi rõ đang tính theo địa chỉ nào.
     */
    public ShippingQuoteResponse quoteForSalesRequest(SalesRequest request, BigDecimal subtotal) {
        if (request == null) {
            return null;
        }
        BigDecimal sub = moneyOrZero(subtotal);
        if (request.getShipAddressId() != null) {
            var chosen = customerAddressRepository.findById(request.getShipAddressId());
            if (chosen.isPresent()) {
                return withBasis(quoteForAddress(chosen.get(), sub), "SHIP_ADDRESS");
            }
            // địa chỉ đã xóa → khớp chữ / mặc định
        }
        var customer = request.getCustomer();
        if (customer == null || customer.getId() == null) {
            return null;
        }
        List<CustomerAddress> addresses =
                customerAddressRepository.findByCustomerIdOrderByDefaultAddressDescIdAsc(customer.getId());
        if (addresses.isEmpty()) {
            return null;
        }
        String contact = normalizeAddress(request.getContactAddress());
        CustomerAddress matched = null;
        if (contact != null) {
            matched = addresses.stream()
                    .filter(a -> addressTextMatches(a, contact))
                    .findFirst()
                    .orElse(null);
        }
        String basis = "MATCHED_TEXT";
        if (matched == null) {
            basis = "DEFAULT";
            matched = addresses.stream()
                    .filter(CustomerAddress::isDefaultAddress)
                    .findFirst()
                    .orElse(addresses.get(0));
        }
        return withBasis(quoteForAddress(matched, sub), basis);
    }

    private static ShippingQuoteResponse withBasis(ShippingQuoteResponse quote, String basis) {
        return quote.withAddress(quote.addressId(), quote.addressText(), basis);
    }

    static boolean addressTextMatches(CustomerAddress address, String contactNormalized) {
        if (address == null || contactNormalized == null || contactNormalized.isEmpty()) {
            return false;
        }
        String formatted = normalizeAddress(formatAddressText(address));
        String line1 = normalizeAddress(address.getLine1());
        if (formatted != null
                && (formatted.equals(contactNormalized)
                        || formatted.contains(contactNormalized)
                        || contactNormalized.contains(formatted))) {
            return true;
        }
        return line1 != null
                && !line1.isEmpty()
                && (contactNormalized.contains(line1) || line1.contains(contactNormalized));
    }

    static String formatAddressText(CustomerAddress address) {
        if (address == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        appendPart(sb, address.getLine1());
        appendPart(sb, address.getWard());
        appendPart(sb, address.getDistrict());
        appendPart(sb, address.getProvince());
        return sb.length() == 0 ? null : sb.toString();
    }

    private static void appendPart(StringBuilder sb, String part) {
        String t = part == null ? null : part.trim();
        if (t == null || t.isEmpty()) {
            return;
        }
        if (sb.length() > 0) {
            sb.append(", ");
        }
        sb.append(t);
    }

    static String normalizeAddress(String raw) {
        if (raw == null) {
            return null;
        }
        String t = raw.trim().toLowerCase().replaceAll("\\s+", " ");
        return t.isEmpty() ? null : t;
    }

    /**
     * Quote theo tọa độ giao — ưu tiên quãng đường Goong (khớp kiểm tra giới hạn km trên form).
     */
    public ShippingQuoteResponse quoteForPoint(
            BigDecimal latitude, BigDecimal longitude, BigDecimal subtotal, BigDecimal fallbackKm) {
        if (latitude == null || longitude == null) {
            return quote(fallbackKm, true, moneyOrZero(subtotal));
        }
        DistanceResult dist = goongGeocodeService.distanceTo(new GeoPoint(latitude, longitude));
        if (dist != null && dist.distanceKm() != null) {
            return quote(dist.distanceKm(), dist.estimated(), moneyOrZero(subtotal));
        }
        return quote(fallbackKm, true, moneyOrZero(subtotal));
    }

    public ShippingQuoteResponse quote(BigDecimal distanceKm, boolean distanceEstimated, BigDecimal subtotal) {
        BigDecimal sub = moneyOrZero(subtotal);
        BigDecimal km = distanceKm == null ? null : distanceKm.setScale(2, RoundingMode.HALF_UP);

        Integer maxKm = appConfigService.maxDeliveryKmOrNull();
        if (maxKm != null && km != null && km.compareTo(BigDecimal.valueOf(maxKm)) > 0) {
            return blocked(
                    km,
                    distanceEstimated,
                    "Khoảng cách vượt giới hạn giao tận nơi (" + maxKm + " km). Vui lòng nhận tại cửa hàng.");
        }

        if (km == null) {
            BigDecimal flat = BigDecimal.valueOf(appConfigService.shippingFeeDelivery());
            return new ShippingQuoteResponse(
                    null,
                    true,
                    false,
                    true,
                    null,
                    flat,
                    flat,
                    false,
                    ZERO,
                    ShippingFeePayer.CUSTOMER,
                    null,
                    DeliveryFeeHandler.SHOP,
                    false);
        }

        int handoff = appConfigService.busHandoffKm();
        boolean atOrBeyondHandoff =
                handoff > 0 && km.compareTo(BigDecimal.valueOf(handoff)) >= 0;
        DeliveryFeeRule matched = atOrBeyondHandoff ? findBusRule(km) : findMatchingRule(km);
        if (matched == null) {
            matched = findMatchingRule(km);
        }
        DeliveryFeeHandler handler = matched != null && matched.getHandler() != null
                ? matched.getHandler()
                : DeliveryFeeHandler.SHOP;
        boolean customerPaysCarrier = atOrBeyondHandoff
                || (matched != null
                        && (matched.isCustomerPaysCarrier() || handler == DeliveryFeeHandler.BUS));

        // Nhà xe: web thu 0đ; feeBeforeWaiver = cước tham chiếu config (khách trả ngoài).
        if (customerPaysCarrier) {
            BigDecimal carrierFee = resolveCarrierFeeReference(matched, km);
            return new ShippingQuoteResponse(
                    km,
                    distanceEstimated,
                    false,
                    true,
                    null,
                    ZERO,
                    carrierFee,
                    false,
                    ZERO,
                    ShippingFeePayer.CUSTOMER,
                    BUS_PAY_OUTSIDE_NOTICE,
                    DeliveryFeeHandler.BUS,
                    true);
        }

        BigDecimal feeBefore = feeFromRule(matched, km);
        int alwaysFreeMaxKm = appConfigService.alwaysFreeShipMaxKm();
        int freeMaxKm = appConfigService.freeShipMaxKm();
        int freeThreshold = appConfigService.freeShipThreshold();
        boolean alwaysFree =
                alwaysFreeMaxKm > 0 && km.compareTo(BigDecimal.valueOf(alwaysFreeMaxKm)) <= 0;
        boolean inThresholdFreeZone = km.compareTo(BigDecimal.valueOf(freeMaxKm)) <= 0;
        boolean thresholdWaived =
                inThresholdFreeZone && sub.compareTo(BigDecimal.valueOf(freeThreshold)) >= 0;
        boolean waived = alwaysFree || thresholdWaived;
        boolean inFreeZone = alwaysFree || inThresholdFreeZone;

        BigDecimal fee = waived ? ZERO : feeBefore;
        BigDecimal waivedAmount = waived ? feeBefore : ZERO;
        ShippingFeePayer payer = waived ? ShippingFeePayer.SHOP : ShippingFeePayer.CUSTOMER;

        return new ShippingQuoteResponse(
                km,
                distanceEstimated,
                inFreeZone,
                true,
                null,
                fee,
                feeBefore,
                waived,
                waivedAmount,
                payer,
                null,
                handler,
                false);
    }

    DeliveryFeeRule findMatchingRule(BigDecimal distanceKm) {
        List<DeliveryFeeRule> rules = feeRuleRepository.findByActiveTrueOrderBySortOrderAscIdAsc();
        if (rules.isEmpty()) {
            return null;
        }
        DeliveryFeeRule matched = rules.stream()
                .filter(r -> matches(r, distanceKm))
                .max(Comparator.comparingInt(DeliveryFeeRule::getSortOrder)
                        .thenComparing(DeliveryFeeRule::getId, Comparator.nullsLast(Long::compareTo)))
                .orElse(null);
        if (matched != null) {
            return matched;
        }
        return rules.stream()
                .filter(r -> r.getToKm() == null)
                .max(Comparator.comparing(DeliveryFeeRule::getFromKm))
                .orElse(null);
    }

    /** Bậc nhà xe khớp km (from inclusive — ≥ ngưỡng handoff). */
    DeliveryFeeRule findBusRule(BigDecimal distanceKm) {
        List<DeliveryFeeRule> rules = feeRuleRepository.findByActiveTrueOrderBySortOrderAscIdAsc();
        DeliveryFeeRule exact = rules.stream()
                .filter(ShippingFeeService::isBusTier)
                .filter(r -> matchesBus(r, distanceKm))
                .max(Comparator.comparingInt(DeliveryFeeRule::getSortOrder)
                        .thenComparing(DeliveryFeeRule::getId, Comparator.nullsLast(Long::compareTo)))
                .orElse(null);
        if (exact != null) {
            return exact;
        }
        // toKm hẹp / chưa sync: lấy bậc BUS gần nhất có from ≤ km.
        return rules.stream()
                .filter(ShippingFeeService::isBusTier)
                .filter(r -> {
                    BigDecimal from = r.getFromKm() == null ? ZERO : r.getFromKm();
                    return distanceKm.compareTo(from) >= 0;
                })
                .max(Comparator.comparing(
                                (DeliveryFeeRule r) -> r.getFromKm() == null ? ZERO : r.getFromKm())
                        .thenComparingInt(DeliveryFeeRule::getSortOrder)
                        .thenComparing(DeliveryFeeRule::getId, Comparator.nullsLast(Long::compareTo)))
                .orElse(null);
    }

    /**
     * Cước nhà xe khách trả khi nhận: ưu tiên bậc BUS khớp km; nếu fee=0 / thiếu BUS
     * thì lấy fee bậc đang khớp (kể cả SHOP bị handoff) hoặc bậc BUS active bất kỳ.
     */
    BigDecimal resolveCarrierFeeReference(DeliveryFeeRule matched, BigDecimal distanceKm) {
        DeliveryFeeRule busRule = isBusTier(matched) ? matched : findBusRule(distanceKm);
        BigDecimal fromBus = busRule != null ? moneyOrZero(busRule.getFee()) : ZERO;
        if (fromBus.signum() > 0) {
            return fromBus;
        }
        if (matched != null) {
            BigDecimal fromMatched = moneyOrZero(matched.getFee());
            if (fromMatched.signum() > 0) {
                return fromMatched;
            }
        }
        List<DeliveryFeeRule> rules = feeRuleRepository.findByActiveTrueOrderBySortOrderAscIdAsc();
        return rules.stream()
                .filter(ShippingFeeService::isBusTier)
                .map(r -> moneyOrZero(r.getFee()))
                .filter(fee -> fee.signum() > 0)
                .max(Comparator.naturalOrder())
                .orElseGet(() -> rules.stream()
                        .map(r -> moneyOrZero(r.getFee()))
                        .filter(fee -> fee.signum() > 0)
                        .max(Comparator.naturalOrder())
                        .orElse(ZERO));
    }

    /** Tính phí theo bảng bậc; không rule → flat config. */
    BigDecimal computeTierFee(BigDecimal distanceKm) {
        return feeFromRule(findMatchingRule(distanceKm), distanceKm);
    }

    BigDecimal feeFromRule(DeliveryFeeRule matched, BigDecimal distanceKm) {
        if (matched == null) {
            return BigDecimal.valueOf(appConfigService.shippingFeeDelivery()).setScale(2, RoundingMode.HALF_UP);
        }
        // Cước tham chiếu nhà xe (không thu trên đơn — dùng qua quote feeBeforeWaiver).
        if (isBusTier(matched)) {
            return moneyOrZero(matched.getFee());
        }
        BigDecimal fee = moneyOrZero(matched.getFee());
        BigDecimal perKm = moneyOrZero(matched.getPerKmOver());
        if (perKm.signum() > 0 && matched.getToKm() == null) {
            BigDecimal base = matched.getFromKm() != null ? matched.getFromKm() : ZERO;
            if (distanceKm.compareTo(base) > 0) {
                BigDecimal over = distanceKm.subtract(base).setScale(0, RoundingMode.CEILING);
                fee = fee.add(perKm.multiply(over));
            }
        }
        return fee.setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * Bậc shop [from, to]: ranh giới to inclusive; from &gt; 0 thì exclusive
     * (8 km thuộc 0–8; &gt;8 thuộc 8–15). Bậc nhà xe: xem {@link #matchesBus}.
     */
    static boolean matches(DeliveryFeeRule rule, BigDecimal km) {
        if (isBusTier(rule)) {
            return matchesBus(rule, km);
        }
        BigDecimal from = rule.getFromKm() == null ? ZERO : rule.getFromKm();
        BigDecimal to = rule.getToKm();
        if (to == null) {
            return km.compareTo(from) > 0 || (from.signum() == 0 && km.compareTo(from) >= 0);
        }
        if (from.signum() == 0) {
            return km.compareTo(from) >= 0 && km.compareTo(to) <= 0;
        }
        return km.compareTo(from) > 0 && km.compareTo(to) <= 0;
    }

    /** Bậc nhà xe: from ≤ km ≤ to (from inclusive — «30 trở lên»). */
    static boolean matchesBus(DeliveryFeeRule rule, BigDecimal km) {
        BigDecimal from = rule.getFromKm() == null ? ZERO : rule.getFromKm();
        BigDecimal to = rule.getToKm();
        if (to == null) {
            return km.compareTo(from) >= 0;
        }
        return km.compareTo(from) >= 0 && km.compareTo(to) <= 0;
    }

    static boolean isBusTier(DeliveryFeeRule rule) {
        return rule != null
                && (rule.getHandler() == DeliveryFeeHandler.BUS || rule.isCustomerPaysCarrier());
    }

    private static ShippingQuoteResponse blocked(BigDecimal km, boolean estimated, String reason) {
        return new ShippingQuoteResponse(
                km,
                estimated,
                false,
                false,
                reason,
                ZERO,
                ZERO,
                false,
                ZERO,
                ShippingFeePayer.CUSTOMER,
                null,
                null,
                false);
    }

    private static BigDecimal moneyOrZero(BigDecimal value) {
        if (value == null) {
            return ZERO;
        }
        return value.setScale(2, RoundingMode.HALF_UP).max(ZERO);
    }
}
