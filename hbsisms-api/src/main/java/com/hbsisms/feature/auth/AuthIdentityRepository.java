package com.hbsisms.feature.auth;

import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AuthIdentityRepository extends JpaRepository<AuthIdentity, Long> {

    @EntityGraph(attributePaths = {"user", "user.role"})
    Optional<AuthIdentity> findByProviderAndProviderUid(String provider, String providerUid);

    boolean existsByUser_IdAndProvider(Long userId, String provider);

    Optional<AuthIdentity> findByUser_IdAndProvider(Long userId, String provider);

    /** Admin đổi SĐT staff → gỡ link Firebase cũ để OTP map lại theo phone mới. */
    void deleteByUser_IdAndProvider(Long userId, String provider);

    void deleteByUser_Id(Long userId);
}
