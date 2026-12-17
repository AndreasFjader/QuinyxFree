package com.quinyx.free.repository;

import com.quinyx.free.model.ShiftTemplate;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ShiftTemplateRepository extends JpaRepository<ShiftTemplate, Long> {

    List<ShiftTemplate> findByOrganizationIdOrderByTitleAsc(Long organizationId);

    Optional<ShiftTemplate> findFirstByOrganizationIdAndTitleIgnoreCase(Long organizationId, String title);

    Optional<ShiftTemplate> findByIdAndOrganizationId(Long id, Long organizationId);

    long countByOrganizationId(Long organizationId);
}
