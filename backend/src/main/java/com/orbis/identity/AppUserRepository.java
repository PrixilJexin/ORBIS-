package com.orbis.identity;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AppUserRepository extends JpaRepository<AppUser, UUID> {
    Optional<AppUser> findByEmailIgnoreCase(String email);
    boolean existsByEmailIgnoreCase(String email);
    Optional<AppUser> findByIdAndTenantId(UUID id, UUID tenantId);
    java.util.List<AppUser> findByTenantIdAndIdIn(UUID tenantId, java.util.Collection<UUID> ids);
    Page<AppUser> findByTenantId(UUID tenantId, Pageable pageable);

    @Query("select u.id from AppUser u join u.roles r where u.tenantId = :t and r = :role and u.status = com.orbis.identity.UserStatus.ACTIVE")
    java.util.List<java.util.UUID> activeIdsWithRole(@Param("t") java.util.UUID tenantId, @Param("role") Role role);

    @Query("select count(u) from AppUser u join u.roles r where u.tenantId = :t and r = :role and u.status = com.orbis.identity.UserStatus.ACTIVE")
    long countActiveWithRole(@Param("t") UUID tenantId, @Param("role") Role role);
}
