package com.orbis.tenancy;

import java.util.UUID;
import org.springframework.data.repository.NoRepositoryBean;
import org.springframework.data.repository.Repository;

/**
 * Base for repositories of tenant-owned entities. Deliberately NOT a CrudRepository: findById/findAll/delete
 * would bypass tenant scoping. Every declared query must take a tenantId (enforced by ArchitectureTest).
 */
@NoRepositoryBean
public interface TenantRepository<T extends TenantOwnedEntity> extends Repository<T, UUID> {
    <S extends T> S save(S entity);
}
