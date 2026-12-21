package com.hbsisms.feature.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hbsisms.TestFixtures;
import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.auth.AuthIdentity;
import com.hbsisms.feature.auth.AuthIdentityRepository;
import com.hbsisms.feature.role.AppRole;
import com.hbsisms.feature.role.Permission;
import com.hbsisms.feature.role.RoleService;
import com.hbsisms.feature.system.NotificationRepository;
import com.hbsisms.feature.user.dto.UserRequest;
import com.hbsisms.feature.user.dto.UserResponse;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.mockito.Mockito;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @Mock
    private UserRepository userRepository;
    @Mock
    private RoleService roleService;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private AuthIdentityRepository authIdentityRepository;
    @Mock
    private NotificationRepository notificationRepository;

    private UserService userService;
    private AppRole adminRole;
    private AppRole salesRole;

    @BeforeEach
    void setUp() {
        userService = new UserService(
                userRepository, roleService, passwordEncoder, authIdentityRepository, notificationRepository);
        adminRole = TestFixtures.role((short) 1, "admin", Set.of(Permission.ADMIN));
        salesRole = TestFixtures.role((short) 3, "sales", Set.of(Permission.ORDERS));
        Mockito.lenient()
                .when(userRepository.findEmployeeCodesByPrefix(EmployeeCodeGenerator.PREFIX))
                .thenReturn(List.of());
    }

    @Test
    void createStaff_normalizesFieldsAndHashesPassword() {
        when(roleService.getAssignableStaffRole((short) 3)).thenReturn(salesRole);
        when(passwordEncoder.encode("Passw0rd!")).thenReturn("hashed");
        when(userRepository.save(any(AppUser.class))).thenAnswer(inv -> inv.getArgument(0));

        UserResponse response = userService.createStaff(
                request(" Mai.Nguyen ", " MAI@HBSISMS.VN ", "0901234567", (short) 3, true, "Passw0rd!"));

        assertThat(response.username()).isEqualTo("mai.nguyen");
        assertThat(response.email()).isEqualTo("mai@hbsisms.vn");
        assertThat(response.phone()).isEqualTo("0901234567");
        assertThat(response.userType()).isEqualTo(UserType.STAFF);
        assertThat(response.roleName()).isEqualTo("sales");
        assertThat(response.employeeCode()).isEqualTo("NV-001");
    }

    @Test
    void deleteStaff_rejectsAdminRole() {
        AppUser admin = TestFixtures.staff(2L, "admin2", adminRole);
        when(userRepository.findWithRoleById(2L)).thenReturn(Optional.of(admin));

        assertThatThrownBy(() -> userService.deleteStaff(2L, 1L))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Quản trị viên")
                .extracting("status")
                .isEqualTo(HttpStatus.CONFLICT);
        verify(userRepository, never()).delete(any(AppUser.class));
    }

    @Test
    void deleteStaff_removesNonAdmin() {
        AppUser sales = TestFixtures.staff(5L, "mai", salesRole);
        when(userRepository.findWithRoleById(5L)).thenReturn(Optional.of(sales));

        userService.deleteStaff(5L, 1L);

        verify(authIdentityRepository).deleteByUser_Id(5L);
        verify(notificationRepository).deleteByUser_Id(5L);
        verify(userRepository).delete(sales);
    }

    @Test
    void createStaff_normalizesPlus84Phone() {
        when(roleService.getAssignableStaffRole((short) 3)).thenReturn(salesRole);
        when(passwordEncoder.encode("Passw0rd!")).thenReturn("hashed");
        when(userRepository.save(any(AppUser.class))).thenAnswer(inv -> inv.getArgument(0));

        UserResponse response = userService.createStaff(
                request("mai", null, "+84 901 234 567", (short) 3, true, "Passw0rd!"));

        assertThat(response.phone()).isEqualTo("0901234567");
    }

    @Test
    void createStaff_withoutPhone_isRejected() {
        assertThatThrownBy(() -> userService.createStaff(request("mai", null, "  ", (short) 3, true, "Passw0rd!")))
                .isInstanceOf(ApiException.class)
                .hasMessage(UserService.PHONE_REQUIRED)
                .extracting("status")
                .isEqualTo(HttpStatus.BAD_REQUEST);
        verify(userRepository, never()).save(any());
    }

    @Test
    void createStaff_withoutPassword_isRejected() {
        assertThatThrownBy(() -> userService.createStaff(request("mai", null, "0901234567", (short) 3, true, null)))
                .isInstanceOf(ApiException.class)
                .extracting("status").isEqualTo(HttpStatus.BAD_REQUEST);
        verify(userRepository, never()).save(any());
    }

    @Test
    void createStaff_duplicateUsername_returns409() {
        when(roleService.getAssignableStaffRole((short) 3)).thenReturn(salesRole);
        when(userRepository.findByUsername("mai")).thenReturn(Optional.of(TestFixtures.staff(9L, "mai", salesRole)));

        assertThatThrownBy(() -> userService.createStaff(request("mai", null, "0901234567", (short) 3, true, "Passw0rd!")))
                .extracting("status").isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void updateStaff_cannotLockSelf() {
        AppUser admin = TestFixtures.staff(1L, "admin", adminRole);
        admin.setPhone("0901111111");
        when(userRepository.findWithRoleById(1L)).thenReturn(Optional.of(admin));

        assertThatThrownBy(() ->
                        userService.updateStaff(1L, request("admin", null, "0901111111", (short) 1, false, null), 1L))
                .extracting("status").isEqualTo(HttpStatus.CONFLICT);
        assertThat(admin.isActive()).isTrue();
    }

    @Test
    void updateStaff_cannotChangeOwnRole() {
        AppUser admin = TestFixtures.staff(1L, "admin", adminRole);
        admin.setPhone("0901111111");
        when(userRepository.findWithRoleById(1L)).thenReturn(Optional.of(admin));

        assertThatThrownBy(() ->
                        userService.updateStaff(1L, request("admin", null, "0901111111", (short) 3, true, null), 1L))
                .extracting("status").isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void updateStaff_deactivatingOtherUser_revokesTheirTokens() {
        AppUser sales = TestFixtures.staff(5L, "mai", salesRole);
        sales.setPhone("0901234567");
        when(userRepository.findWithRoleById(5L)).thenReturn(Optional.of(sales));
        when(roleService.getAssignableStaffRole((short) 3)).thenReturn(salesRole);
        when(userRepository.findByUsername("mai")).thenReturn(Optional.of(sales));
        when(userRepository.saveAndFlush(sales)).thenReturn(sales);

        UserResponse response =
                userService.updateStaff(5L, request("mai", null, "0901234567", (short) 3, false, null), 1L);

        assertThat(response.isActive()).isFalse();
        verify(userRepository).incrementTokenVersion(5L);
    }

    @Test
    void updateStaff_phoneChange_clearsPhoneVerifiedAtAndUnlinksFirebase() {
        AppUser sales = TestFixtures.staff(5L, "mai", salesRole);
        sales.setPhone("0901234567");
        sales.setPhoneVerifiedAt(java.time.Instant.parse("2026-01-01T00:00:00Z"));
        when(userRepository.findWithRoleById(5L)).thenReturn(Optional.of(sales));
        when(roleService.getAssignableStaffRole((short) 3)).thenReturn(salesRole);
        when(userRepository.findByUsername("mai")).thenReturn(Optional.of(sales));
        when(userRepository.saveAndFlush(sales)).thenReturn(sales);

        userService.updateStaff(5L, request("mai", null, "0909999999", (short) 3, true, null), 1L);

        assertThat(sales.getPhone()).isEqualTo("0909999999");
        assertThat(sales.getPhoneVerifiedAt()).isNull();
        verify(authIdentityRepository).deleteByUser_IdAndProvider(5L, AuthIdentity.PROVIDER_FIREBASE);
    }

    @Test
    void updateStaff_samePhone_keepsFirebaseLink() {
        AppUser sales = TestFixtures.staff(5L, "mai", salesRole);
        sales.setPhone("0901234567");
        when(userRepository.findWithRoleById(5L)).thenReturn(Optional.of(sales));
        when(roleService.getAssignableStaffRole((short) 3)).thenReturn(salesRole);
        when(userRepository.findByUsername("mai")).thenReturn(Optional.of(sales));
        when(userRepository.saveAndFlush(sales)).thenReturn(sales);

        userService.updateStaff(5L, request("mai", null, "0901234567", (short) 3, true, null), 1L);

        verify(authIdentityRepository, never()).deleteByUser_IdAndProvider(any(), any());
    }

    @Test
    void updateStaff_withPassword_resetsHashAndRevokesTokens() {
        AppUser sales = TestFixtures.staff(5L, "mai", salesRole);
        sales.setPhone("0901234567");
        sales.setPasswordHash("old-hash");
        when(userRepository.findWithRoleById(5L)).thenReturn(Optional.of(sales));
        when(roleService.getAssignableStaffRole((short) 3)).thenReturn(salesRole);
        when(userRepository.findByUsername("mai")).thenReturn(Optional.of(sales));
        when(passwordEncoder.encode("NewPass12")).thenReturn("new-hash");
        when(userRepository.saveAndFlush(sales)).thenReturn(sales);

        userService.updateStaff(5L, request("mai", null, "0901234567", (short) 3, true, "NewPass12"), 1L);

        assertThat(sales.getPasswordHash()).isEqualTo("new-hash");
        verify(userRepository).incrementTokenVersion(5L);
    }

    @Test
    void updateStaff_blankPassword_keepsHash() {
        AppUser sales = TestFixtures.staff(5L, "mai", salesRole);
        sales.setPhone("0901234567");
        sales.setPasswordHash("old-hash");
        when(userRepository.findWithRoleById(5L)).thenReturn(Optional.of(sales));
        when(roleService.getAssignableStaffRole((short) 3)).thenReturn(salesRole);
        when(userRepository.findByUsername("mai")).thenReturn(Optional.of(sales));
        when(userRepository.saveAndFlush(sales)).thenReturn(sales);

        userService.updateStaff(5L, request("mai", null, "0901234567", (short) 3, true, null), 1L);

        assertThat(sales.getPasswordHash()).isEqualTo("old-hash");
        verify(userRepository, never()).incrementTokenVersion(5L);
    }

    @Test
    void updateStaff_customerAccount_isNotFound() {
        AppUser customer = TestFixtures.staff(8L, "khach", salesRole);
        customer.setUserType(UserType.CUSTOMER);
        when(userRepository.findWithRoleById(8L)).thenReturn(Optional.of(customer));

        assertThatThrownBy(() ->
                        userService.updateStaff(8L, request("khach", null, "0901234567", (short) 3, true, null), 1L))
                .extracting("status").isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void updateStaff_ownerCannotEditAdminAccountOrPassword() {
        AppUser admin = TestFixtures.staff(1L, "admin", adminRole);
        admin.setPhone("0901111111");
        admin.setPasswordHash("old-hash");
        when(userRepository.findWithRoleById(1L)).thenReturn(Optional.of(admin));

        assertThatThrownBy(() -> userService.updateStaff(
                        1L, request("admin", null, "0901111111", (short) 1, true, "NewPass12"), 7L, "owner"))
                .isInstanceOf(ApiException.class)
                .hasMessage(UserService.ADMIN_ONLY)
                .extracting("status")
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(admin.getPasswordHash()).isEqualTo("old-hash");
        verify(userRepository, never()).saveAndFlush(any());
    }

    @Test
    void updateStaff_ownerCannotPromoteStaffToAdmin() {
        AppUser sales = TestFixtures.staff(5L, "mai", salesRole);
        sales.setPhone("0901234567");
        when(userRepository.findWithRoleById(5L)).thenReturn(Optional.of(sales));
        when(roleService.getAssignableStaffRole((short) 1)).thenReturn(adminRole);

        assertThatThrownBy(() -> userService.updateStaff(
                        5L, request("mai", null, "0901234567", (short) 1, true, null), 7L, "owner"))
                .extracting("status")
                .isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void createStaff_ownerCannotCreateAdmin() {
        when(roleService.getAssignableStaffRole((short) 1)).thenReturn(adminRole);

        assertThatThrownBy(() -> userService.createStaff(
                        request("newadmin", null, "0901234567", (short) 1, true, "Passw0rd!"), "owner"))
                .extracting("status")
                .isEqualTo(HttpStatus.FORBIDDEN);
        verify(userRepository, never()).save(any());
    }

    private static UserRequest request(
            String username, String email, String phone, short roleId, boolean active, String password) {
        return new UserRequest(username, "Nguyễn Thị Mai", email, phone, roleId, "Kinh doanh", null, active, password);
    }
}
