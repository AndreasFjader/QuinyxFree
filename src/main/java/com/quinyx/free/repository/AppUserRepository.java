package com.quinyx.free.repository;

import com.quinyx.free.model.AppUser;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface AppUserRepository extends JpaRepository<AppUser, Long> {

    @EntityGraph(attributePaths = "organization")
    Optional<AppUser> findByEmailIgnoreCase(String email);

    boolean existsByEmailIgnoreCase(String email);

    List<AppUser> findByOrganizationId(Long organizationId);

    /** The highest all-digit badge number in use, or 0 when there is none. */
    @Query(value = "SELECT COALESCE(MAX(CAST(badge_number AS UNSIGNED)), 0) FROM users WHERE badge_number REGEXP '^[0-9]+$'",
            nativeQuery = true)
    long findHighestNumericBadgeNumber();

    Optional<AppUser> findByIdAndOrganizationId(Long id, Long organizationId);
}
