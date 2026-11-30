package com.hbsisms.security;

import com.hbsisms.feature.user.AppUser;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

@Service
public class TokenService {

    /** Claim holding {@link AppUser#getTokenVersion()}; bumping the version revokes all issued tokens. */
    public static final String VERSION_CLAIM = "ver";

    /** Present (true) on a "Duy trì đăng nhập" token, so a refresh keeps the long lifetime. */
    public static final String REMEMBER_CLAIM = "rem";

    private final JwtEncoder jwtEncoder;
    private final SecurityProperties properties;
    private final Clock clock;

    public TokenService(JwtEncoder jwtEncoder, SecurityProperties properties, Clock clock) {
        this.jwtEncoder = jwtEncoder;
        this.properties = properties;
        this.clock = clock;
    }

    /** Normal session token ({@code app.security.jwt.access-token-ttl}, default 8h). */
    public IssuedToken issue(AppUser user) {
        return issue(user, properties.jwt().accessTokenTtl(), false);
    }

    /** "Duy trì đăng nhập" token ({@code app.security.jwt.remember-me-ttl}, default 30 days). */
    public IssuedToken issueRemembered(AppUser user) {
        return issue(user, properties.jwt().rememberMeTtl(), true);
    }

    public static boolean isRemembered(Jwt jwt) {
        return Boolean.TRUE.equals(jwt.getClaimAsBoolean(REMEMBER_CLAIM));
    }

    private IssuedToken issue(AppUser user, Duration ttl, boolean remember) {
        Instant now = clock.instant();
        Instant expiresAt = now.plus(ttl);
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer(properties.jwt().issuer())
                .issuedAt(now)
                .expiresAt(expiresAt)
                .subject(String.valueOf(user.getId()))
                .claim(VERSION_CLAIM, user.getTokenVersion());
        if (remember) {
            claims.claim(REMEMBER_CLAIM, true);
        }
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        String value = jwtEncoder.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
        return new IssuedToken(value, expiresAt);
    }

    public record IssuedToken(String value, Instant expiresAt) {
    }
}
