package com.hbsisms.feature.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hbsisms.TestFixtures;
import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.auth.dto.LoginResponse;
import com.hbsisms.feature.auth.dto.OtpLoginRequest;
import com.hbsisms.feature.auth.firebase.FirebaseTokenVerifier;
import com.hbsisms.feature.auth.firebase.VerifiedFirebaseToken;
import com.hbsisms.feature.customer.CustomerRepository;
import com.hbsisms.feature.role.DefaultRoles;
import com.hbsisms.feature.role.Permission;
import com.hbsisms.feature.role.RoleRepository;
import com.hbsisms.feature.system.AuditLogService;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import com.hbsisms.security.SecurityProperties;
import com.hbsisms.security.TokenService;
import com.hbsisms.security.TokenService.IssuedToken;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;

/** "Duy trì đăng nhập": customer gets the long token, staff never; refresh keeps the token kind. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AuthServiceRememberMeTest {

    private static final Instant NOW = Instant.parse("2026-01-01T08:00:00Z");
    private static final String UID = "firebase-uid-9";
    private static final String PHONE = "0909999999";
    private static final IssuedToken SHORT = new IssuedToken("jwt-short", NOW.plus(Duration.ofHours(8)));
    private static final IssuedToken LONG = new IssuedToken("jwt-long", NOW.plus(Duration.ofDays(30)));

    @Mock
    private UserRepository userRepository;
    @Mock
    private AuthIdentityRepository authIdentityRepository;
    @Mock
    private CustomerRepository customerRepository;
    @Mock
    private RoleRepository roleRepository;
    @Mock
    private AuditLogService auditLogService;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private TokenService tokenService;
    @Mock
    private LoginAttemptService loginAttempts;
    @Mock
    private FirebaseTokenVerifier firebaseTokenVerifier;

    private AuthService authService;
    private AppUser customer;
    private AppUser staff;

    @BeforeEach
    void setUp() {
        when(passwordEncoder.encode(any())).thenReturn("dummy-hash");
        SecurityProperties properties = new SecurityProperties(
                new SecurityProperties.Jwt("x".repeat(32), "test", Duration.ofHours(8)),
                new SecurityProperties.Cors(List.of("http://localhost")),
                new SecurityProperties.Login(5, Duration.ofMinutes(15), true));
        authService = new AuthService(
                userRepository,
                authIdentityRepository,
                customerRepository,
                roleRepository,
                auditLogService,
                passwordEncoder,
                tokenService,
                loginAttempts,
                firebaseTokenVerifier,
                properties,
                Clock.fixed(NOW, ZoneOffset.UTC));
        customer = TestFixtures.staff(21L, "kh21", TestFixtures.role((short) 9, DefaultRoles.CUSTOMER, Set.of()));
        customer.setPhone(PHONE);
        staff = TestFixtures.staff(22L, "kho2", TestFixtures.role((short) 2, "warehouse", Set.of(Permission.INVENTORY)));
        staff.setPhone(PHONE);
        when(tokenService.issue(any(AppUser.class))).thenReturn(SHORT);
        when(tokenService.issueRemembered(any(AppUser.class))).thenReturn(LONG);
    }

    @Test
    void loginWithOtp_customerTicked_getsLongToken() {
        givenOtpLoginAs(customer);

        LoginResponse response = authService.loginWithOtp(new OtpLoginRequest("tok", true));

        assertThat(response.token()).isEqualTo("jwt-long");
        assertThat(response.expiresAt()).isEqualTo(NOW.plus(Duration.ofDays(30)));
        verify(tokenService, never()).issue(any());
    }

    @Test
    void loginWithOtp_customerNotTicked_getsNormalToken() {
        givenOtpLoginAs(customer);

        LoginResponse ticketFalse = authService.loginWithOtp(new OtpLoginRequest("tok", false));
        LoginResponse missing = authService.loginWithOtp(new OtpLoginRequest("tok"));

        assertThat(ticketFalse.token()).isEqualTo("jwt-short");
        assertThat(missing.token()).isEqualTo("jwt-short");
        verify(tokenService, never()).issueRemembered(any());
    }

    @Test
    void loginWithOtp_staffTicked_stillGetsNormalToken() {
        givenOtpLoginAs(staff);

        LoginResponse response = authService.loginWithOtp(new OtpLoginRequest("tok", true));

        assertThat(response.token()).isEqualTo("jwt-short");
        verify(tokenService, never()).issueRemembered(any());
    }

    @Test
    void refresh_keepsTokenKind() {
        when(userRepository.findWithRoleById(21L)).thenReturn(Optional.of(customer));

        assertThat(authService.refresh(21L, true).token()).isEqualTo("jwt-long");
        assertThat(authService.refresh(21L, false).token()).isEqualTo("jwt-short");
    }

    @Test
    void refresh_lockedUser_forbidden() {
        customer.setActive(false);
        when(userRepository.findWithRoleById(21L)).thenReturn(Optional.of(customer));

        assertThatThrownBy(() -> authService.refresh(21L, true))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getStatus())
                .isEqualTo(HttpStatus.FORBIDDEN);
        verify(tokenService, never()).issueRemembered(any());
    }

    private void givenOtpLoginAs(AppUser owner) {
        AuthIdentity identity = new AuthIdentity();
        identity.setUser(owner);
        identity.setProvider(AuthIdentity.PROVIDER_FIREBASE);
        identity.setProviderUid(UID);
        when(firebaseTokenVerifier.verify("tok")).thenReturn(new VerifiedFirebaseToken(UID, PHONE));
        when(authIdentityRepository.findByProviderAndProviderUid(AuthIdentity.PROVIDER_FIREBASE, UID))
                .thenReturn(Optional.of(identity));
        when(userRepository.findWithRoleById(owner.getId())).thenReturn(Optional.of(owner));
    }
}
