package com.orbis.identity;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MfaRecoveryCodeRepository extends JpaRepository<MfaRecoveryCode, UUID> {
    Optional<MfaRecoveryCode> findByUserIdAndCodeHash(UUID userId, String codeHash);

    long countByUserIdAndUsedAtIsNull(UUID userId);

    @Modifying @Query("delete from MfaRecoveryCode c where c.userId = :u")
    int deleteForUser(@Param("u") UUID userId);
}
