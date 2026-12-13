package com.hbsisms.feature.sales;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.common.text.Strings;
import com.hbsisms.feature.customer.CustomerAddress;
import com.hbsisms.feature.goong.GeoDistance;
import com.hbsisms.feature.goong.GeoPoint;
import com.hbsisms.feature.role.DefaultRoles;
import com.hbsisms.feature.sales.dto.CarrierStopSuggestResponse;
import com.hbsisms.feature.sales.dto.ShippingCarrierDriverInputRequest;
import com.hbsisms.feature.sales.dto.ShippingCarrierInputRequest;
import com.hbsisms.feature.sales.dto.ShippingCarrierStopInputRequest;
import com.hbsisms.feature.sales.dto.StaffShipperOptionResponse;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import com.hbsisms.feature.user.UserType;
import java.math.BigDecimal;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ShippingCarrierService {

    /** Role được chọn làm người giao — không gồm admin / owner. */
    private static final Set<String> SHIPPER_STAFF_ROLES = Set.of(DefaultRoles.SALES, DefaultRoles.WAREHOUSE);

    /** Di động VN: 0 + đầu 3–9 + 8 số — khách bấm gọi thẳng tài xế nên phải đúng số. */
    private static final Pattern VN_MOBILE = Pattern.compile("^0[3-9]\\d{8}$");

    private final ShippingCarrierRepository carrierRepository;
    private final ShippingCarrierStopRepository stopRepository;
    private final ShippingCarrierDriverRepository driverRepository;
    private final DeliveryRepository deliveryRepository;
    private final UserRepository userRepository;

    public ShippingCarrierService(
            ShippingCarrierRepository carrierRepository,
            ShippingCarrierStopRepository stopRepository,
            ShippingCarrierDriverRepository driverRepository,
            DeliveryRepository deliveryRepository,
            UserRepository userRepository) {
        this.carrierRepository = carrierRepository;
        this.stopRepository = stopRepository;
        this.driverRepository = driverRepository;
        this.deliveryRepository = deliveryRepository;
        this.userRepository = userRepository;
    }

    @Transactional(readOnly = true)
    public List<ShippingCarrier> list(boolean activeOnly) {
        if (activeOnly) {
            return carrierRepository.findByActiveTrueOrderBySortOrderAscIdAsc();
        }
        return carrierRepository.findAllByOrderBySortOrderAscIdAsc();
    }

    @Transactional(readOnly = true)
    public List<ShippingCarrierStop> listStops(Long carrierId) {
        requireCarrier(carrierId);
        return stopRepository.findByCarrier_IdOrderBySortOrderAscIdAsc(carrierId);
    }

    @Transactional
    public ShippingCarrier create(ShippingCarrierInputRequest request) {
        ShippingCarrier carrier = new ShippingCarrier();
        apply(carrier, request);
        if (carrier.getSortOrder() == 0) {
            carrier.setSortOrder((int) carrierRepository.count() * 10 + 10);
        }
        return carrierRepository.save(carrier);
    }

    @Transactional
    public ShippingCarrier update(Long id, ShippingCarrierInputRequest request) {
        ShippingCarrier carrier = requireCarrier(id);
        apply(carrier, request);
        return carrierRepository.save(carrier);
    }

    @Transactional
    public void delete(Long id) {
        ShippingCarrier carrier = requireCarrier(id);
        if (idsWithDeliveries().contains(id)) {
            throw ApiException.conflict("Nhà xe đã có chuyến giao, bạn chuyển sang Ngừng dùng nhé");
        }
        carrierRepository.delete(carrier);
    }

    /** Nhà xe đã có chuyến giao thì chỉ ngừng dùng, không xóa. */
    @Transactional(readOnly = true)
    public Set<Long> idsWithDeliveries() {
        return carrierRepository.findIdsWithDeliveries();
    }

    @Transactional
    public ShippingCarrierStop createStop(Long carrierId, ShippingCarrierStopInputRequest request) {
        ShippingCarrier carrier = requireCarrier(carrierId);
        ShippingCarrierStop stop = new ShippingCarrierStop();
        stop.setCarrier(carrier);
        applyStop(stop, request);
        if (stop.getSortOrder() == 0) {
            stop.setSortOrder((int) stopRepository.countByCarrier_Id(carrierId) * 10 + 10);
        }
        return stopRepository.save(stop);
    }

    @Transactional
    public ShippingCarrierStop updateStop(Long carrierId, Long stopId, ShippingCarrierStopInputRequest request) {
        ShippingCarrierStop stop = requireStop(carrierId, stopId);
        applyStop(stop, request);
        return stopRepository.save(stop);
    }

    @Transactional
    public void deleteStop(Long carrierId, Long stopId) {
        ShippingCarrierStop stop = requireStop(carrierId, stopId);
        stopRepository.delete(stop);
    }

    @Transactional(readOnly = true)
    public List<ShippingCarrierDriver> listDrivers(Long carrierId) {
        requireCarrier(carrierId);
        return driverRepository.findByCarrier_IdOrderByIdAsc(carrierId);
    }

    @Transactional
    public ShippingCarrierDriver createDriver(Long carrierId, ShippingCarrierDriverInputRequest request) {
        ShippingCarrierDriver driver = new ShippingCarrierDriver();
        driver.setCarrier(requireCarrier(carrierId));
        applyDriver(driver, request);
        return driverRepository.save(driver);
    }

    @Transactional
    public ShippingCarrierDriver updateDriver(
            Long carrierId, Long driverId, ShippingCarrierDriverInputRequest request) {
        ShippingCarrierDriver driver = requireDriver(carrierId, driverId);
        applyDriver(driver, request);
        return driverRepository.save(driver);
    }

    @Transactional
    public void deleteDriver(Long carrierId, Long driverId) {
        driverRepository.delete(requireDriver(carrierId, driverId));
    }

    /** Tài xế được chọn lúc bắt đầu giao — phải thuộc đúng nhà xe đã chọn. */
    @Transactional(readOnly = true)
    public ShippingCarrierDriver requireDriverOfCarrier(Long carrierId, Long driverId) {
        if (driverId == null) {
            throw ApiException.badRequest("Vui lòng chọn tài xế");
        }
        return driverRepository
                .findByIdAndCarrier_Id(driverId, carrierId)
                .orElseThrow(() -> ApiException.badRequest("Tài xế không còn trong danh sách của nhà xe này"));
    }

    /**
     * Gợi ý nhà xe theo điểm dừng gần khách nhất của từng nhà xe (Haversine).
     * Mỗi nhà xe active chỉ một dòng — điểm active gần nhất có tọa độ.
     */
    @Transactional(readOnly = true)
    public List<CarrierStopSuggestResponse> suggestForDelivery(Long deliveryId) {
        if (deliveryId == null) {
            throw ApiException.badRequest("Thiếu deliveryId");
        }
        Delivery delivery = deliveryRepository
                .findById(deliveryId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy đợt giao"));
        GeoPoint customer = resolveCustomerPoint(delivery);
        if (customer == null) {
            return List.of();
        }

        List<ShippingCarrierStop> stops =
                stopRepository.findByCarrier_ActiveTrueAndActiveTrueOrderByCarrier_SortOrderAscIdAsc();
        Map<Long, CarrierStopSuggestResponse> bestByCarrier = new LinkedHashMap<>();
        for (ShippingCarrierStop stop : stops) {
            if (stop.getLatitude() == null || stop.getLongitude() == null) {
                continue;
            }
            ShippingCarrier carrier = stop.getCarrier();
            if (carrier == null || !carrier.isActive() || !stop.isActive()) {
                continue;
            }
            BigDecimal km = GeoDistance.kmBetween(
                    customer, new GeoPoint(stop.getLatitude(), stop.getLongitude()));
            CarrierStopSuggestResponse current = bestByCarrier.get(carrier.getId());
            if (current == null || km.compareTo(current.distanceKm()) < 0) {
                bestByCarrier.put(
                        carrier.getId(),
                        new CarrierStopSuggestResponse(
                                carrier.getId(),
                                carrier.displayName(),
                                carrier.getPhone(),
                                stop.getId(),
                                stop.getName(),
                                stop.getAddressText(),
                                km));
            }
        }
        List<CarrierStopSuggestResponse> out = new ArrayList<>(bestByCarrier.values());
        out.sort(Comparator.comparing(CarrierStopSuggestResponse::distanceKm)
                .thenComparing(CarrierStopSuggestResponse::carrierId));
        return out;
    }

    @Transactional(readOnly = true)
    public ShippingCarrierStop requireActiveStop(Long stopId) {
        if (stopId == null) {
            throw ApiException.badRequest("Vui lòng chọn điểm dừng nhà xe");
        }
        ShippingCarrierStop stop = stopRepository
                .findById(stopId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy điểm dừng nhà xe"));
        if (!stop.isActive() || stop.getCarrier() == null || !stop.getCarrier().isActive()) {
            throw ApiException.badRequest("Điểm dừng hoặc nhà xe không còn hoạt động");
        }
        if (stop.getLatitude() == null || stop.getLongitude() == null) {
            throw ApiException.badRequest("Điểm dừng thiếu tọa độ");
        }
        return stop;
    }

    /**
     * Người giao loại «Nhân viên»: chỉ role nhân viên ({@code sales}, {@code warehouse}).
     * Không lấy admin / owner / customer.
     */
    @Transactional(readOnly = true)
    public List<StaffShipperOptionResponse> staffOptions() {
        Collator nameOrder = Collator.getInstance(Locale.forLanguageTag("vi"));
        return userRepository.findByRole_CodeInAndActiveTrue(SHIPPER_STAFF_ROLES).stream()
                .filter(u -> u.getUserType() == UserType.STAFF)
                .sorted(Comparator.comparing(
                        u -> u.getFullName() == null ? "" : u.getFullName(), nameOrder))
                .map(ShippingCarrierService::toStaffOption)
                .toList();
    }

    static GeoPoint resolveCustomerPoint(Delivery delivery) {
        if (delivery == null) {
            return null;
        }
        SalesOrder order = delivery.getOrder();
        if (order != null && order.getShipLat() != null && order.getShipLng() != null) {
            return new GeoPoint(order.getShipLat(), order.getShipLng());
        }
        CustomerAddress address = delivery.getAddress();
        if (address != null && address.getLatitude() != null && address.getLongitude() != null) {
            return new GeoPoint(address.getLatitude(), address.getLongitude());
        }
        return null;
    }

    private ShippingCarrier requireCarrier(Long id) {
        return carrierRepository
                .findById(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy nhà xe"));
    }

    private ShippingCarrierStop requireStop(Long carrierId, Long stopId) {
        requireCarrier(carrierId);
        return stopRepository
                .findByIdAndCarrier_Id(stopId, carrierId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy điểm dừng"));
    }

    private ShippingCarrierDriver requireDriver(Long carrierId, Long driverId) {
        requireCarrier(carrierId);
        return driverRepository
                .findByIdAndCarrier_Id(driverId, carrierId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy tài xế"));
    }

    private void applyDriver(ShippingCarrierDriver driver, ShippingCarrierDriverInputRequest request) {
        String name = Strings.trimToNull(request.name());
        if (name == null) {
            throw ApiException.badRequest("Vui lòng nhập tên tài xế");
        }
        String phone = normalizeDriverPhone(request.phone());
        driverRepository
                .findFirstByCarrier_IdAndPhone(driver.getCarrier().getId(), phone)
                .filter(other -> !other.getId().equals(driver.getId()))
                .ifPresent(other -> {
                    throw ApiException.conflict(
                            "Số " + phone + " đã có trong nhà xe này (tài xế " + other.getName() + ")");
                });
        driver.setName(name);
        driver.setPhone(phone);
        String plate = Strings.trimToNull(request.licensePlate());
        driver.setLicensePlate(plate == null ? null : plate.toUpperCase(Locale.ROOT));
    }

    static String normalizeDriverPhone(String raw) {
        String value = Strings.trimToNull(raw);
        if (value == null) {
            throw ApiException.badRequest("Vui lòng nhập số điện thoại tài xế");
        }
        String digits = value.replaceAll("[\\s.()-]", "");
        if (digits.startsWith("+84")) {
            digits = "0" + digits.substring(3);
        }
        if (!VN_MOBILE.matcher(digits).matches()) {
            throw ApiException.badRequest("Số điện thoại tài xế phải là số di động 10 số (đầu 03–09)");
        }
        return digits;
    }

    private static StaffShipperOptionResponse toStaffOption(AppUser user) {
        return new StaffShipperOptionResponse(user.getId(), user.getFullName(), user.getEmployeeCode());
    }

    private static void apply(ShippingCarrier carrier, ShippingCarrierInputRequest request) {
        String name = Strings.trimToNull(request.name());
        if (name == null) {
            throw ApiException.badRequest("Tên nhà xe bắt buộc");
        }
        carrier.setName(name);
        carrier.setRoute(Strings.trimToNull(request.route()));
        carrier.setPhone(Strings.trimToNull(request.phone()));
        carrier.setNote(Strings.trimToNull(request.note()));
        if (request.active() != null) {
            carrier.setActive(request.active());
        }
        if (request.sortOrder() != null) {
            carrier.setSortOrder(request.sortOrder());
        }
    }

    private static void applyStop(ShippingCarrierStop stop, ShippingCarrierStopInputRequest request) {
        String name = Strings.trimToNull(request.name());
        String address = Strings.trimToNull(request.addressText());
        if (name == null) {
            throw ApiException.badRequest("Tên điểm dừng bắt buộc");
        }
        if (address == null) {
            throw ApiException.badRequest("Địa chỉ điểm dừng bắt buộc");
        }
        if (request.latitude() == null || request.longitude() == null) {
            throw ApiException.badRequest("Điểm dừng cần tọa độ (lat/lng)");
        }
        stop.setName(name);
        stop.setAddressText(address);
        stop.setLatitude(request.latitude());
        stop.setLongitude(request.longitude());
        if (request.active() != null) {
            stop.setActive(request.active());
        }
        if (request.sortOrder() != null) {
            stop.setSortOrder(request.sortOrder());
        }
    }
}
