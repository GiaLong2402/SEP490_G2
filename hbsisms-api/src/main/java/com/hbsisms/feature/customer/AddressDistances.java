package com.hbsisms.feature.customer;

import com.hbsisms.feature.goong.DistanceResult;
import com.hbsisms.feature.goong.GeoPoint;
import com.hbsisms.feature.goong.GoongGeocodeService;
import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Một nguồn km duy nhất cho địa chỉ khách: <b>đường đi Goong trước, chim bay sau</b>.
 *
 * <ul>
 *   <li>Đã lưu km đường đi ({@code distanceEstimated=false}) → dùng luôn, không gọi Goong.
 *   <li>Chưa có km / km chỉ là ước tính → gọi Goong; có đường đi thì ghi đè, lỗi thì chim bay.
 *   <li>Không bao giờ để km chim bay đè lên km đường đi của cùng một ghim.
 *   <li>Không có tọa độ → km nhập tay (ước tính).
 * </ul>
 *
 * Báo giá, đặt đơn (storefront + internal), tạo chuyến giao và job khởi động đều đi qua đây,
 * nên phí lúc xem = phí lúc đặt.
 */
public final class AddressDistances {

    private AddressDistances() {}

    /**
     * Km chuẩn của địa chỉ; cập nhật entity khi có km tốt hơn (người gọi trong transaction ghi sẽ lưu).
     *
     * @return {@code null} khi không có địa chỉ / không có km
     */
    public static DistanceResult resolve(CustomerAddress address, GoongGeocodeService goong) {
        if (address == null) {
            return null;
        }
        if (address.getLatitude() == null || address.getLongitude() == null) {
            return address.getDistanceKm() == null ? null : new DistanceResult(address.getDistanceKm(), true);
        }
        if (address.getDistanceKm() != null && !address.isDistanceEstimated()) {
            return new DistanceResult(address.getDistanceKm(), false);
        }
        DistanceResult fresh = goong.distanceTo(new GeoPoint(address.getLatitude(), address.getLongitude()));
        if (fresh == null || fresh.distanceKm() == null) {
            return address.getDistanceKm() == null ? null : new DistanceResult(address.getDistanceKm(), true);
        }
        apply(address, fresh, goong.deliveryRadiusKm());
        return fresh;
    }

    /**
     * Tính lại km cho ghim (lưu địa chỉ / khởi động). Nếu Goong lỗi (chỉ có chim bay) mà ghim
     * không đổi và đang có km đường đi → giữ km đường đi.
     *
     * @return true nếu entity thay đổi
     */
    public static boolean recompute(CustomerAddress address, GeoPoint point, GoongGeocodeService goong) {
        boolean samePoint = samePoint(address, point);
        address.setLatitude(point.latitude());
        address.setLongitude(point.longitude());
        DistanceResult fresh = goong.distanceTo(point);
        if (fresh == null || fresh.distanceKm() == null) {
            return false;
        }
        if (fresh.estimated()
                && samePoint
                && address.getDistanceKm() != null
                && !address.isDistanceEstimated()) {
            return syncRadius(address, goong.deliveryRadiusKm());
        }
        boolean changed = address.getDistanceKm() == null
                || address.getDistanceKm().compareTo(fresh.distanceKm()) != 0
                || address.isDistanceEstimated() != fresh.estimated();
        apply(address, fresh, goong.deliveryRadiusKm());
        return changed || syncRadius(address, goong.deliveryRadiusKm());
    }

    private static void apply(CustomerAddress address, DistanceResult dist, BigDecimal radius) {
        address.setDistanceKm(dist.distanceKm());
        address.setDistanceEstimated(dist.estimated());
        address.setInDeliveryRadius(CustomerAddressService.isInDeliveryRadius(dist.distanceKm(), radius));
    }

    private static boolean syncRadius(CustomerAddress address, BigDecimal radius) {
        boolean in = CustomerAddressService.isInDeliveryRadius(address.getDistanceKm(), radius);
        if (in == address.isInDeliveryRadius()) {
            return false;
        }
        address.setInDeliveryRadius(in);
        return true;
    }

    private static boolean samePoint(CustomerAddress address, GeoPoint point) {
        return address.getLatitude() != null
                && address.getLongitude() != null
                && point.latitude() != null
                && point.longitude() != null
                && scale6(address.getLatitude()).compareTo(scale6(point.latitude())) == 0
                && scale6(address.getLongitude()).compareTo(scale6(point.longitude())) == 0;
    }

    /** Cột lat/lng là numeric(9,6). */
    private static BigDecimal scale6(BigDecimal v) {
        return v.setScale(6, RoundingMode.HALF_UP);
    }
}
