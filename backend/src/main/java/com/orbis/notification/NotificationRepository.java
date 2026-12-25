package com.orbis.notification;

import com.orbis.tenancy.TenantRepository;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface NotificationRepository extends TenantRepository<Notification> {
    Optional<Notification> findByIdAndTenantIdAndUserId(UUID id, UUID tenantId, UUID userId);

    @Query("select n from Notification n where n.tenantId = :tenantId and n.userId = :userId and (:unreadOnly = false or n.readAt is null)")
    Page<Notification> mine(@Param("tenantId") UUID tenantId, @Param("userId") UUID userId, @Param("unreadOnly") boolean unreadOnly, Pageable pageable);

    long countByTenantIdAndUserIdAndReadAtIsNull(UUID tenantId, UUID userId);

    @Modifying
    @Query("update Notification n set n.readAt = current_timestamp where n.tenantId = :tenantId and n.userId = :userId and n.readAt is null")
    int markAllRead(@Param("tenantId") UUID tenantId, @Param("userId") UUID userId);
}
