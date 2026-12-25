package com.orbis.identity;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {
    Optional<RefreshToken> findByTokenHash(String tokenHash);

    @Modifying @Query("update RefreshToken t set t.revokedAt = current_timestamp where t.familyId = :f and t.revokedAt is null")
    int revokeFamily(@Param("f") UUID familyId);

    @Modifying @Query("update RefreshToken t set t.revokedAt = current_timestamp where t.userId = :u and t.revokedAt is null")
    int revokeAllForUser(@Param("u") UUID userId);

    @Modifying @Query("update RefreshToken t set t.revokedAt = current_timestamp where t.userId = :u and t.familyId <> :keep and t.revokedAt is null")
    int revokeOthers(@Param("u") UUID userId, @Param("keep") UUID keepFamily);
}
