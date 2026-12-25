package com.orbis.identity;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserSessionRepository extends JpaRepository<UserSession, UUID> {
    @Query("select s from UserSession s where s.userId = :u and s.revokedAt is null and s.expiresAt > current_timestamp order by s.lastUsedAt desc")
    List<UserSession> active(@Param("u") UUID userId);

    @Query("select count(s) > 0 from UserSession s where s.id = :id and s.revokedAt is null")
    boolean isOpen(@Param("id") UUID id);

    @Modifying @Query("update UserSession s set s.revokedAt = current_timestamp where s.id = :id and s.revokedAt is null")
    int revoke(@Param("id") UUID id);

    @Modifying @Query("update UserSession s set s.revokedAt = current_timestamp where s.userId = :u and s.revokedAt is null")
    int revokeAllForUser(@Param("u") UUID userId);

    @Modifying @Query("update UserSession s set s.revokedAt = current_timestamp where s.userId = :u and s.id <> :keep and s.revokedAt is null")
    int revokeOthers(@Param("u") UUID userId, @Param("keep") UUID keep);
}
