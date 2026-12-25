package com.orbis.identity;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserTokenRepository extends JpaRepository<UserToken, UUID> {
    Optional<UserToken> findByTokenHashAndPurpose(String tokenHash, UserToken.Purpose purpose);

    @Modifying @Query("update UserToken t set t.usedAt = current_timestamp where t.userId = :u and t.purpose = :p and t.usedAt is null")
    int invalidateOpen(@Param("u") UUID userId, @Param("p") UserToken.Purpose purpose);
}
