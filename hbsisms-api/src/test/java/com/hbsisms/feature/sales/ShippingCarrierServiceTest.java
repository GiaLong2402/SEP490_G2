package com.hbsisms.feature.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hbsisms.feature.role.AppRole;
import com.hbsisms.feature.role.DefaultRoles;
import com.hbsisms.feature.sales.dto.StaffShipperOptionResponse;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import com.hbsisms.feature.user.UserType;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ShippingCarrierServiceTest {

    @Mock
    private ShippingCarrierRepository carrierRepository;
    @Mock
    private UserRepository userRepository;

    private ShippingCarrierService service;

    @BeforeEach
    void setUp() {
        service = new ShippingCarrierService(carrierRepository, userRepository);
    }

    @Test
    void staffOptions_onlyActiveSalesRole_sortedByName() {
        AppUser salesB = staff(3L, "Bình Sales", DefaultRoles.SALES);
        AppUser salesA = staff(5L, "An Sales", DefaultRoles.SALES);
        when(userRepository.findByRole_CodeAndActiveTrue(DefaultRoles.SALES))
                .thenReturn(List.of(salesB, salesA));

        List<StaffShipperOptionResponse> options = service.staffOptions();

        assertThat(options).extracting(StaffShipperOptionResponse::fullName)
                .containsExactly("An Sales", "Bình Sales");
        assertThat(options).extracting(StaffShipperOptionResponse::id).containsExactly(5L, 3L);
        verify(userRepository).findByRole_CodeAndActiveTrue(DefaultRoles.SALES);
    }

    private static AppUser staff(long id, String name, String roleCode) {
        AppUser user = new AppUser();
        setId(user, id);
        user.setFullName(name);
        user.setEmployeeCode("NV-" + id);
        user.setUserType(UserType.STAFF);
        user.setActive(true);
        user.setRole(new AppRole(roleCode, roleCode, List.of()));
        return user;
    }

    private static void setId(Object entity, long id) {
        try {
            var field = entity.getClass().getDeclaredField("id");
            field.setAccessible(true);
            field.set(entity, id);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
