package com.hbsisms.feature.sales;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.common.text.Strings;
import com.hbsisms.feature.role.DefaultRoles;
import com.hbsisms.feature.sales.dto.ShippingCarrierInputRequest;
import com.hbsisms.feature.sales.dto.StaffShipperOptionResponse;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import java.text.Collator;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ShippingCarrierService {

    private final ShippingCarrierRepository carrierRepository;
    private final UserRepository userRepository;

    public ShippingCarrierService(ShippingCarrierRepository carrierRepository, UserRepository userRepository) {
        this.carrierRepository = carrierRepository;
        this.userRepository = userRepository;
    }

    @Transactional(readOnly = true)
    public List<ShippingCarrier> list(boolean activeOnly) {
        if (activeOnly) {
            return carrierRepository.findByActiveTrueOrderBySortOrderAscIdAsc();
        }
        return carrierRepository.findAllByOrderBySortOrderAscIdAsc();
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
        ShippingCarrier carrier = carrierRepository
                .findById(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy nhà xe"));
        apply(carrier, request);
        return carrierRepository.save(carrier);
    }

    @Transactional
    public void delete(Long id) {
        ShippingCarrier carrier = carrierRepository
                .findById(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy nhà xe"));
        carrierRepository.delete(carrier);
    }

    /**
     * Người giao loại «Nhân viên»: chỉ role sales (Nhân viên bán hàng).
     * Không lấy owner / admin / warehouse / tài khoản nội bộ khác.
     */
    @Transactional(readOnly = true)
    public List<StaffShipperOptionResponse> staffOptions() {
        Collator nameOrder = Collator.getInstance(Locale.forLanguageTag("vi"));
        return userRepository.findByRole_CodeAndActiveTrue(DefaultRoles.SALES).stream()
                .sorted(Comparator.comparing(
                        u -> u.getFullName() == null ? "" : u.getFullName(), nameOrder))
                .map(ShippingCarrierService::toStaffOption)
                .toList();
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
}
