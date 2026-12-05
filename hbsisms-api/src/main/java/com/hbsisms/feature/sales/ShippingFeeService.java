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
    private static final BigDecimal FAR_NOTICE_KM = new BigDecimal("30");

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
        BigDecimal km = address.getDistanceKm();
        boolean estimated = true;
        if (address.getLatitude() != null && address.getLongitude() != null) {
            DistanceResult dist = goongGeocodeService.distanceTo(
                    new GeoPoint(address.getLatitude(), address.getLongitude()));
            if (dist != null && dist.distanceKm() != null) {
                km = dist.distanceKm();
                estimated = dist.estimated();
            }
        }
        return quote(km, estimated, moneyOrZero(subtotal));
    }

    public ShippingQuoteResponse quote(BigDecimal distanceKm, boolean distanceEstimated, BigDecimal subtotal) {
        BigDecimal sub = moneyOrZero(subtotal);
        BigDecimal km = distanceKm == null ? null : distanceKm.setScale(2, RoundingMode.HALF_UP);

        Integer maxKm = appConfigService.maxDeliveryKmOrNull();
        if (maxKm != null && km != null && km.compareTo(BigDecimal.valueOf(maxKm)) > 0) {
            return new ShippingQuoteResponse(
                    km,
                    distanceEstimated,
                    false,
                    false,
                    "Khoảng cách vượt giới hạn giao tận nơi (" + maxKm + " km). Vui lòng nhận tại cửa hàng.",
                    ZERO,
                    ZERO,
                    false,
                    ZERO,
                    ShippingFeePayer.CUSTOMER,
                    null);
        }

        if (km == null) {
            // Không có km → dùng flat fallback (không miễn phí theo vùng)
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
                    null);
        }

        BigDecimal feeBefore = computeTierFee(km);
        int freeMaxKm = appConfigService.freeShipMaxKm();
        int freeThreshold = appConfigService.freeShipThreshold();
        boolean inFreeZone = km.compareTo(BigDecimal.valueOf(freeMaxKm)) <= 0;
        boolean waived = inFreeZone && sub.compareTo(BigDecimal.valueOf(freeThreshold)) >= 0;

        BigDecimal fee = waived ? ZERO : feeBefore;
        BigDecimal waivedAmount = waived ? feeBefore : ZERO;
        ShippingFeePayer payer = waived ? ShippingFeePayer.SHOP : ShippingFeePayer.CUSTOMER;

        String notice = null;
        if (km.compareTo(FAR_NOTICE_KM) > 0) {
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
                notice);
    }

    /** Tính phí theo bảng bậc; không rule → flat config. */
    BigDecimal computeTierFee(BigDecimal distanceKm) {
        List<DeliveryFeeRule> rules = feeRuleRepository.findByActiveTrueOrderBySortOrderAscIdAsc();
        if (rules.isEmpty()) {
            return BigDecimal.valueOf(appConfigService.shippingFeeDelivery()).setScale(2, RoundingMode.HALF_UP);
        }

        DeliveryFeeRule matched = rules.stream()
                .filter(r -> matches(r, distanceKm))
                .max(Comparator.comparingInt(DeliveryFeeRule::getSortOrder)
                        .thenComparing(DeliveryFeeRule::getId, Comparator.nullsLast(Long::compareTo)))
                .orElse(null);

        if (matched == null) {
            // ngoài mọi bậc đóng → lấy bậc mở (toKm null) lớn nhất, hoặc flat
            matched = rules.stream()
                    .filter(r -> r.getToKm() == null)
                    .max(Comparator.comparing(DeliveryFeeRule::getFromKm))
                    .orElse(null);
        }
        if (matched == null) {
            return BigDecimal.valueOf(appConfigService.shippingFeeDelivery()).setScale(2, RoundingMode.HALF_UP);
        }

        BigDecimal fee = moneyOrZero(matched.getFee());
        BigDecimal perKm = moneyOrZero(matched.getPerKmOver());
        // Bậc mở (> fromKm): fee + per_km_over × ceil(km − fromKm), vd 45km → 50k + 15×2k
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
        // Inclusive upper bound when from==0 or when km is exactly to of this tier
        // and next tier starts at same to: prefer closed tier that contains km with from < km <= to
        // except first tier 0–8 includes 0.
        if (from.signum() == 0) {
            return km.compareTo(from) >= 0 && km.compareTo(to) <= 0;
        }
        return km.compareTo(from) > 0 && km.compareTo(to) <= 0;
    }

    private static BigDecimal moneyOrZero(BigDecimal value) {
        if (value == null) {
            return ZERO;
        }
        return value.setScale(2, RoundingMode.HALF_UP).max(ZERO);
    }
}
