package com.cms.permission.repository;

import com.cms.permission.domain.Permission;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface PermissionRepository extends JpaRepository<Permission, UUID> {

    @Query(value = """
            select p.module || ':' || p.action
              from permissions p
              join role_permissions rp on rp.permission_id = p.id
             where rp.role_id = :roleId
            """, nativeQuery = true)
    List<String> findPermissionKeysByRoleId(@Param("roleId") UUID roleId);
}
