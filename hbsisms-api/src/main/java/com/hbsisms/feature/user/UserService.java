package com.hbsisms.feature.user;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.common.text.Strings;
import com.hbsisms.common.web.PageRequests;
import com.hbsisms.common.web.PageResponse;
import com.hbsisms.feature.auth.AuthIdentity;
import com.hbsisms.feature.auth.AuthIdentityRepository;
import com.hbsisms.feature.role.AppRole;
import com.hbsisms.feature.role.DefaultRoles;
import com.hbsisms.feature.role.RoleService;
import com.hbsisms.feature.system.NotificationRepository;
import com.hbsisms.feature.user.dto.UserRequest;
import com.hbsisms.feature.user.dto.UserResponse;
import com.hbsisms.security.PasswordPolicy;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Staff account management (admin screen). */
@Service
@Transactional(readOnly = true)
public class UserService {

    private static final Sort DEFAULT_SORT = Sort.by(Sort.Direction.ASC, "id");
    /** Di động VN: 0 + đầu 3–9 + 8 số — khớp FE / PhoneNumbers (OTP). */
    private static final Pattern VN_MOBILE = Pattern.compile("^0[3-9]\\d{8}$");
    static final String PHONE_REQUIRED = "Số điện thoại là bắt buộc với tài khoản nội bộ";
    static final String PHONE_INVALID = "Số điện thoại phải là di động Việt Nam (đầu 03–09, 10 số)";
    static final String ADMIN_ONLY = "Chỉ Quản trị viên mới được tạo hoặc sửa tài khoản Quản trị viên";

    private final UserRepository userRepository;
    private final RoleService roleService;
    private final PasswordEncoder passwordEncoder;
    private final AuthIdentityRepository authIdentityRepository;
    private final NotificationRepository notificationRepository;

    public UserService(
            UserRepository userRepository,
            RoleService roleService,
            PasswordEncoder passwordEncoder,
            AuthIdentityRepository authIdentityRepository,
            NotificationRepository notificationRepository) {
        this.userRepository = userRepository;
        this.roleService = roleService;
        this.passwordEncoder = passwordEncoder;
        this.authIdentityRepository = authIdentityRepository;
        this.notificationRepository = notificationRepository;
    }

    public PageResponse<UserResponse> searchStaff(String keyword, Short roleId, int page, int pageSize) {
        return PageResponse.from(userRepository
                .findAll(UserSpecifications.staffSearch(keyword, roleId), PageRequests.of(page, pageSize, DEFAULT_SORT))
                .map(UserResponse::from));
    }

    UserResponse createStaff(UserRequest request) {
        return createStaff(request, DefaultRoles.ADMIN);
    }

    /** Chỉ Quản trị viên được tạo tài khoản vai trò Quản trị viên. */
    @Transactional
    public UserResponse createStaff(UserRequest request, String actorRoleCode) {
        if (!isAdmin(actorRoleCode) && isAdminRoleId(request.roleId())) {
            throw ApiException.forbidden(ADMIN_ONLY);
        }
        String password = requirePassword(request.password(), true);
        AppUser user = new AppUser();
        user.setUserType(UserType.STAFF);
        user.setPasswordHash(passwordEncoder.encode(password));
        applyProfile(user, request, null, true);
        return UserResponse.from(userRepository.save(user));
    }

    UserResponse updateStaff(Long id, UserRequest request, Long actorId) {
        return updateStaff(id, request, actorId, DefaultRoles.ADMIN);
    }

    /** Người không phải Quản trị viên không sửa được tài khoản Quản trị viên, cũng không nâng ai lên Quản trị viên. */
    @Transactional
    public UserResponse updateStaff(Long id, UserRequest request, Long actorId, String actorRoleCode) {
        AppUser user = userRepository.findWithRoleById(id)
                .filter(found -> found.getUserType() == UserType.STAFF)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy người dùng"));
        if (!isAdmin(actorRoleCode) && (isAdminUser(user) || isAdminRoleId(request.roleId()))) {
            throw ApiException.forbidden(ADMIN_ONLY);
        }
        boolean deactivating = user.isActive() && !request.isActive();
        if (id.equals(actorId) && (deactivating || !Objects.equals(roleIdOf(user), request.roleId()))) {
            throw ApiException.conflict("Không thể tự khóa hoặc đổi vai trò của chính mình");
        }
        applyProfile(user, request, id, false);
        String newPassword = requirePassword(request.password(), false);
        boolean passwordReset = newPassword != null;
        if (passwordReset) {
            user.setPasswordHash(passwordEncoder.encode(newPassword));
        }
        AppUser saved = userRepository.saveAndFlush(user);
        if (deactivating || passwordReset) {
            userRepository.incrementTokenVersion(id);
        }
        return UserResponse.from(saved);
    }

    /**
     * Xóa cứng tài khoản nhân viên (không phải admin). Tài khoản đã gắn chứng từ sẽ bị từ chối —
     * khi đó hãy khóa ({@code isActive=false}) thay vì xóa.
     */
    @Transactional
    public void deleteStaff(Long id, Long actorId) {
        if (id.equals(actorId)) {
            throw ApiException.conflict("Không thể tự xóa tài khoản đang đăng nhập");
        }
        AppUser user = userRepository.findWithRoleById(id)
                .filter(found -> found.getUserType() == UserType.STAFF)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy người dùng"));
        if (isAdminUser(user)) {
            throw ApiException.conflict("Không thể xóa tài khoản Quản trị viên");
        }
        authIdentityRepository.deleteByUser_Id(id);
        notificationRepository.deleteByUser_Id(id);
        try {
            userRepository.delete(user);
            userRepository.flush();
        } catch (DataIntegrityViolationException ex) {
            throw ApiException.conflict(
                    "Không thể xóa vì tài khoản đã phát sinh dữ liệu — hãy khóa tài khoản thay vì xóa");
        }
    }

    /**
     * @param required true = create (must have password); false = update (blank = keep current).
     * @return normalized password, or {@code null} when optional and blank
     */
    static String requirePassword(String raw, boolean required) {
        String password = Strings.trimToNull(raw);
        if (password == null) {
            if (required) {
                throw ApiException.badRequest("Mật khẩu là bắt buộc khi tạo tài khoản");
            }
            return null;
        }
        if (!PasswordPolicy.isAcceptable(password)) {
            throw ApiException.badRequest(
                    "Mật khẩu phải từ " + PasswordPolicy.MIN_LENGTH + " ký tự và tối đa "
                            + PasswordPolicy.MAX_BYTES + " byte");
        }
        return password;
    }

    private void applyProfile(AppUser user, UserRequest request, Long currentId, boolean creating) {
        String username = Strings.normalizeKey(request.username());
        String email = Strings.normalizeKey(request.email());
        String phone = requireStaffPhone(request.phone());
        String employeeCode = Strings.trimToNull(request.employeeCode());
        if (creating && employeeCode == null) {
            employeeCode = nextEmployeeCode();
        } else if (!creating && employeeCode == null) {
            // Giữ mã cũ khi form để trống — không xoá mã đã cấp.
            employeeCode = user.getEmployeeCode();
        }
        AppRole role = roleService.getAssignableStaffRole(request.roleId());

        ensureUnique(username, userRepository::findByUsername, currentId, "Tên đăng nhập " + username + " đã tồn tại");
        ensureUnique(email, userRepository::findByEmail, currentId, "Email " + email + " đã tồn tại");
        ensureUnique(phone, userRepository::findByPhone, currentId, "Số điện thoại " + phone + " đã tồn tại");
        ensureUnique(employeeCode, userRepository::findByEmployeeCode, currentId,
                "Mã nhân viên " + employeeCode + " đã tồn tại");

        boolean phoneChanged = user.getPhone() == null || !phone.equals(user.getPhone());
        user.setUsername(username);
        user.setEmail(email);
        user.setFullName(request.fullName().trim());
        user.setPhone(phone);
        if (phoneChanged) {
            // OTP lần sau map theo SĐT mới — gỡ Firebase UID gắn user cũ (tránh dính tài khoản trước).
            user.setPhoneVerifiedAt(null);
            if (currentId != null) {
                authIdentityRepository.deleteByUser_IdAndProvider(currentId, AuthIdentity.PROVIDER_FIREBASE);
            }
        }
        user.setPosition(Strings.trimToNull(request.position()));
        user.setEmployeeCode(employeeCode);
        user.setRole(role);
        user.setActive(request.isActive());
    }

    private String nextEmployeeCode() {
        return EmployeeCodeGenerator.nextCode(
                userRepository.findEmployeeCodesByPrefix(EmployeeCodeGenerator.PREFIX));
    }

    /** Inter 2 task 3 — staff accounts always have a VN mobile used for OTP login. */
    static String requireStaffPhone(String raw) {
        String value = Strings.trimToNull(raw);
        if (value == null) {
            throw ApiException.badRequest(PHONE_REQUIRED);
        }
        String digits = value.replaceAll("[\\s.-]", "");
        if (digits.startsWith("+84")) {
            digits = "0" + digits.substring(3);
        } else if (digits.startsWith("84") && digits.length() == 11) {
            digits = "0" + digits.substring(2);
        }
        if (!VN_MOBILE.matcher(digits).matches()) {
            throw ApiException.badRequest(PHONE_INVALID);
        }
        return digits;
    }

    private static void ensureUnique(
            String value, Function<String, Optional<AppUser>> finder, Long currentId, String message) {
        if (value == null) {
            return;
        }
        boolean takenByOther = finder.apply(value).filter(other -> !other.getId().equals(currentId)).isPresent();
        if (takenByOther) {
            throw ApiException.conflict(message);
        }
    }

    private static Short roleIdOf(AppUser user) {
        return user.getRole() == null ? null : user.getRole().getId();
    }

    private static boolean isAdmin(String roleCode) {
        return DefaultRoles.ADMIN.equals(roleCode);
    }

    private static boolean isAdminUser(AppUser user) {
        return user.getRole() != null && isAdmin(user.getRole().getCode());
    }

    private boolean isAdminRoleId(Short roleId) {
        return roleId != null && isAdmin(roleService.getAssignableStaffRole(roleId).getCode());
    }
}
