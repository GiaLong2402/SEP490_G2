package com.hbsisms.feature.goong;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.goong.dto.GeoLocateResponse;
import com.hbsisms.feature.goong.dto.GeoPlaceDetailResponse;
import com.hbsisms.feature.goong.dto.GeoPlaceSuggestionResponse;
import com.hbsisms.feature.goong.dto.GeoReverseResponse;
import com.hbsisms.feature.goong.dto.GeoShopResponse;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Authenticated helpers for map UI (shop, geocode, reverse, place autocomplete). */
@RestController
@RequestMapping("/geo")
public class GeoController {

    private final GoongGeocodeService goongGeocodeService;

    public GeoController(GoongGeocodeService goongGeocodeService) {
        this.goongGeocodeService = goongGeocodeService;
    }

    @GetMapping("/shop")
    public GeoShopResponse shop() {
        GeoPoint shop = goongGeocodeService.shopLocation();
        return new GeoShopResponse(shop.latitude(), shop.longitude(), goongGeocodeService.deliveryRadiusKm());
    }

    @GetMapping("/geocode")
    public GeoLocateResponse geocode(@RequestParam String address) {
        if (!StringUtils.hasText(address)) {
            throw ApiException.badRequest("Địa chỉ là bắt buộc");
        }
        requireGoong();
        GeoPoint point = goongGeocodeService
                .geocode(address.trim())
                .orElseThrow(() -> ApiException.badRequest("Không tìm thấy tọa độ cho địa chỉ này"));
        // Khớp checkout quote: ưu tiên đường đi Goong; lỗi → chim bay.
        DistanceResult dist = goongGeocodeService.distanceTo(point);
        boolean estimated;
        BigDecimal km;
        if (dist != null && dist.distanceKm() != null) {
            km = dist.distanceKm();
            estimated = dist.estimated();
        } else {
            km = GeoDistance.kmBetween(goongGeocodeService.shopLocation(), point);
            estimated = true;
        }
        BigDecimal radius = goongGeocodeService.deliveryRadiusKm();
        boolean inRadius = km != null && radius != null && km.compareTo(radius) <= 0;
        return new GeoLocateResponse(point.latitude(), point.longitude(), km, inRadius, estimated);
    }

    /** Gợi ý địa điểm khi gõ (vd. form điểm dừng nhà xe). */
    @GetMapping("/autocomplete")
    public List<GeoPlaceSuggestionResponse> autocomplete(
            @RequestParam String input,
            @RequestParam(required = false) BigDecimal latitude,
            @RequestParam(required = false) BigDecimal longitude) {
        if (!StringUtils.hasText(input)) {
            return List.of();
        }
        requireGoong();
        GeoPoint bias = latitude != null && longitude != null ? new GeoPoint(latitude, longitude) : null;
        return goongGeocodeService.autocomplete(input.trim(), bias);
    }

    /** Chi tiết địa điểm sau khi chọn một gợi ý. */
    @GetMapping("/place-detail")
    public GeoPlaceDetailResponse placeDetail(@RequestParam String placeId) {
        if (!StringUtils.hasText(placeId)) {
            throw ApiException.badRequest("Thiếu placeId");
        }
        requireGoong();
        return goongGeocodeService
                .placeDetail(placeId.trim())
                .orElseThrow(() -> ApiException.badRequest("Không lấy được chi tiết địa điểm"));
    }

    @GetMapping("/reverse")
    public GeoReverseResponse reverse(
            @RequestParam BigDecimal lat, @RequestParam BigDecimal lng) {
        requireGoong();
        return goongGeocodeService
                .reverse(lat, lng)
                .orElseThrow(() -> ApiException.badRequest("Không đọc được địa chỉ từ vị trí này"));
    }

    private void requireGoong() {
        if (!goongGeocodeService.enabled()) {
            throw ApiException.badRequest("Goong chưa được cấu hình (GOONG_API_KEY)");
        }
    }
}
