package com.hbsisms.feature.role;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.hbsisms.TestFixtures;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

@ExtendWith(MockitoExtension.class)
class RoleServiceTest {

    @Mock
    private RoleRepository roleRepository;

    private RoleService roleService;

    @BeforeEach
    void setUp() {
        roleService = new RoleService(roleRepository);
    }

    @Test
    void ownerCannotChangeAdminRolePermissions() {
        AppRole admin = TestFixtures.role((short) 1, DefaultRoles.ADMIN, Set.of(Permission.ADMIN));
        when(roleRepository.findById((short) 1)).thenReturn(Optional.of(admin));

        assertThatThrownBy(() -> roleService.updatePermissions(
                        (short) 1, Set.of(Permission.ADMIN, Permission.ORDERS), DefaultRoles.OWNER))
                .extracting("status")
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(admin.hasPermission(Permission.ORDERS)).isFalse();
    }

    @Test
    void ownerCanChangeOtherRolePermissions() {
        AppRole sales = TestFixtures.role((short) 3, "sales", Set.of(Permission.ORDERS));
        when(roleRepository.findById((short) 3)).thenReturn(Optional.of(sales));

        roleService.updatePermissions((short) 3, Set.of(Permission.ORDERS, Permission.CUSTOMERS), DefaultRoles.OWNER);

        assertThat(sales.hasPermission(Permission.CUSTOMERS)).isTrue();
    }
}
