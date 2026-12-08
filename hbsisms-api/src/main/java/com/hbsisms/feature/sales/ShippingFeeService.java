package com.hbsisms.feature.sales;

import com.hbsisms.common.exception.ApiException;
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
        if (address.getLatitude() != null && address.getLongitude() != null) {
            return quoteForPoint(address.getLatitude(), address.getLongitude(), subtotal, address.getDistanceKm());
        }
        return quote(address.getDistanceKm(), true, moneyOrZero(subtotal));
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
                    false,
                    false);
        }

        DeliveryFeeRule matched = findMatchingRule(km);
        DeliveryFeeHandler handler = matched != null && matched.getHandler() != null
                ? matched.getHandler()
                : DeliveryFeeHandler.SHOP;
        int handoffKm = appConfigService.busHandoffKm();
        boolean beyondBusHandoff =
                handoffKm > 0 && km.compareTo(BigDecimal.valueOf(handoffKm)) >= 0;
        boolean customerPaysCarrier = matched != null
                && (matched.isCustomerPaysCarrier() || handler == DeliveryFeeHandler.BUS);

        // Nhà xe: checkout chưa thu tiền; Sales báo cước rồi khách mới đồng ý và thanh toán.
        if (beyondBusHandoff || customerPaysCarrier) {
            // Không lấy note bậc cũ («trả thẳng nhà xe») — dùng cấu hình bus_fee_notice.
            String notice = appConfigService.busFeeNotice();
            return new ShippingQuoteResponse(
                    km,
                    distanceEstimated,
                    false,
                    true,
                    null,
                    ZERO,
                    ZERO,
                    false,
                    ZERO,
                    ShippingFeePayer.CUSTOMER,
                    notice,
                    DeliveryFeeHandler.BUS,
                    true,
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

        String notice = null;
        int handoff = appConfigService.busHandoffKm();
        if (handoff > 0 && km.compareTo(BigDecimal.valueOf(handoff)) > 0) {
            notice = "Giao xa, thời gian giao có thể lâu hơn.";
        }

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
                notice,
                handler,
                false,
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

    /** Tính phí theo bảng bậc; không rule → flat config. */
    BigDecimal computeTierFee(BigDecimal distanceKm) {
        return feeFromRule(findMatchingRule(distanceKm), distanceKm);
    }

    BigDecimal feeFromRule(DeliveryFeeRule matched, BigDecimal distanceKm) {
        if (matched == null) {
            return BigDecimal.valueOf(appConfigService.shippingFeeDelivery()).setScale(2, RoundingMode.HALF_UP);
        }
        if (matched.isCustomerPaysCarrier() || matched.getHandler() == DeliveryFeeHandler.BUS) {
            return ZERO;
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
     * Bậc [from, to]: from ≤ km ≤ to (to inclusive).
     * Bậc mở to=null: km &gt; from (hoặc ≥ from nếu là bậc đầu).
     * Ranh giới: 8 km thuộc bậc 0–8; &gt;8 thuộc 8–15.
     */
    static boolean matches(DeliveryFeeRule rule, BigDecimal km) {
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
                false,
                false);
    }

    private static BigDecimal moneyOrZero(BigDecimal value) {
        if (value == null) {
            return ZERO;
        }
        return value.setScale(2, RoundingMode.HALF_UP).max(ZERO);
    }
}
