package com.hbsisms.feature.system;

import com.hbsisms.feature.role.DefaultRoles;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;

/** Ghi thông báo cho staff theo mã role (sales / warehouse / owner / admin / …). */
@Service
public class StaffNotifier {

    private final UserRepository userRepository;
    private final NotificationService notificationService;

    public StaffNotifier(UserRepository userRepository, NotificationService notificationService) {
        this.userRepository = userRepository;
        this.notificationService = notificationService;
    }

    /** Sales + Chủ — đơn mới, khách đồng ý/từ chối báo giá, … (không gửi admin). */
    public int notifySalesOps(String type, String title, String body, String link) {
        return notifyRoles(List.of(DefaultRoles.SALES, DefaultRoles.OWNER), type, title, body, link);
    }

    /** Kho + Chủ — tồn thấp, … (không gửi admin). */
    public int notifyWarehouseOps(String type, String title, String body, String link) {
        return notifyRoles(
                List.of(DefaultRoles.WAREHOUSE, DefaultRoles.OWNER), type, title, body, link);
    }

    /** @return số thông báo đã ghi */
    public int notifyRoles(Collection<String> roleCodes, String type, String title, String body, String link) {
        if (roleCodes == null || roleCodes.isEmpty()) {
            return 0;
        }
        Set<Long> seen = new LinkedHashSet<>();
        int count = 0;
        for (String role : roleCodes) {
            if (role == null || role.isBlank()) {
                continue;
            }
            for (AppUser user : userRepository.findByRole_CodeAndActiveTrue(role.trim())) {
                if (user.getId() == null || !seen.add(user.getId())) {
                    continue;
                }
                notificationService.notifyUser(user, type, title, body, link);
                count++;
            }
        }
        return count;
    }
}
