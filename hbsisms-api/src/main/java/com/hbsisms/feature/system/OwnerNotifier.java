package com.hbsisms.feature.system;

import com.hbsisms.feature.role.DefaultRoles;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import org.springframework.stereotype.Service;

/** Ghi thông báo cho Chủ + Quản trị đang hoạt động (demo thường đăng nhập admin). */
@Service
public class OwnerNotifier {

    private final UserRepository userRepository;
    private final NotificationService notificationService;

    public OwnerNotifier(UserRepository userRepository, NotificationService notificationService) {
        this.userRepository = userRepository;
        this.notificationService = notificationService;
    }

    /** @return số thông báo đã ghi */
    public int notifyOwners(String type, String title, String body, String link) {
        int count = 0;
        for (String role : new String[] {DefaultRoles.OWNER, DefaultRoles.ADMIN}) {
            for (AppUser user : userRepository.findByRole_CodeAndActiveTrue(role)) {
                notificationService.notifyUser(user, type, title, body, link);
                count++;
            }
        }
        return count;
    }
}
