package com.hbsisms.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.hbsisms.TestFixtures;
import com.hbsisms.feature.role.DefaultRoles;
import com.hbsisms.feature.user.AppUser;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

/** "Duy trì đăng nhập": real HS256 encode/decode, checks lifetime and the remember claim. */
class TokenServiceRememberTest {

    private static final Instant NOW = Instant.parse("2026-01-01T08:00:00Z");

    private TokenService tokenService;
    private JwtDecoder decoder;
    private AppUser user;

    @BeforeEach
    void setUp() {
        SecurityProperties properties = new SecurityProperties(
                new SecurityProperties.Jwt("x".repeat(32), "test", Duration.ofHours(8), Duration.ofDays(30)),
                new SecurityProperties.Cors(List.of("http://localhost")),
                new SecurityProperties.Login(5, Duration.ofMinutes(15), true));
        JwtConfig config = new JwtConfig();
        var key = config.jwtSecretKey(properties);
        tokenService = new TokenService(config.jwtEncoder(key), properties, Clock.fixed(NOW, ZoneOffset.UTC));
        // Decoder without the expiry validator: the fixed clock is in the past.
        var nimbus = org.springframework.security.oauth2.jwt.NimbusJwtDecoder.withSecretKey(key).build();
        nimbus.setJwtValidator(jwt -> org.springframework.security.oauth2.core.OAuth2TokenValidatorResult.success());
        decoder = nimbus;
        user = TestFixtures.staff(5L, "kh1", TestFixtures.role((short) 9, DefaultRoles.CUSTOMER, Set.of()));
    }

    @Test
    void issue_normalToken_lasts8hWithoutRememberClaim() {
        TokenService.IssuedToken token = tokenService.issue(user);

        Jwt jwt = decoder.decode(token.value());
        assertThat(token.expiresAt()).isEqualTo(NOW.plus(Duration.ofHours(8)));
        assertThat(TokenService.isRemembered(jwt)).isFalse();
        assertThat(jwt.getSubject()).isEqualTo("5");
    }

    @Test
    void issueRemembered_lasts30DaysAndCarriesRememberClaim() {
        TokenService.IssuedToken token = tokenService.issueRemembered(user);

        Jwt jwt = decoder.decode(token.value());
        assertThat(token.expiresAt()).isEqualTo(NOW.plus(Duration.ofDays(30)));
        assertThat(TokenService.isRemembered(jwt)).isTrue();
    }

    @Test
    void jwtProperties_bindFromConfig_withAndWithoutRememberTtl() {
        java.util.Map<String, String> base = new java.util.HashMap<>(java.util.Map.of(
                "app.security.jwt.secret", "x".repeat(32),
                "app.security.jwt.issuer", "test",
                "app.security.jwt.access-token-ttl", "PT8H",
                "app.security.cors.allowed-origins", "http://localhost",
                "app.security.login.max-failed-attempts", "5",
                "app.security.login.lock-duration", "PT15M",
                "app.security.login.password-login-all-roles", "true"));
        var binder = new org.springframework.boot.context.properties.bind.Binder(
                new org.springframework.boot.context.properties.source.MapConfigurationPropertySource(base));
        assertThat(binder.bind("app.security", SecurityProperties.class).get().jwt().rememberMeTtl())
                .isEqualTo(Duration.ofDays(30));

        base.put("app.security.jwt.remember-me-ttl", "P7D");
        binder = new org.springframework.boot.context.properties.bind.Binder(
                new org.springframework.boot.context.properties.source.MapConfigurationPropertySource(base));
        assertThat(binder.bind("app.security", SecurityProperties.class).get().jwt().rememberMeTtl())
                .isEqualTo(Duration.ofDays(7));
    }

    @Test
    void jwtProperties_rememberTtlDefaultsTo30Days() {
        SecurityProperties.Jwt jwt = new SecurityProperties.Jwt("x".repeat(32), "test", Duration.ofHours(8));

        assertThat(jwt.rememberMeTtl()).isEqualTo(Duration.ofDays(30));
    }
}
