package com.cms.user.repository;

import com.cms.user.domain.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserRepository extends JpaRepository<User, UUID>, JpaSpecificationExecutor<User> {

    Optional<User> findByEmail(String email);

    boolean existsByEmail(String email);

    long countByRoleId(UUID roleId);

    @Query("select u.roleId as roleId, count(u) as total from User u group by u.roleId")
    List<RoleUserCount> countGroupedByRole();

    /** Projection for per-role user counts (one query for the whole role list). */
    interface RoleUserCount {
        UUID getRoleId();

        long getTotal();
    }
}
