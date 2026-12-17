package com.quinyx.free.repository;

import com.quinyx.free.model.Shift;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface ShiftRepository extends JpaRepository<Shift, Long> {

    @EntityGraph(attributePaths = "employee")
    List<Shift> findByOrganizationIdAndDateBetweenOrderByDateAscStartAsc(Long organizationId, LocalDate from, LocalDate to);

    Optional<Shift> findByIdAndOrganizationId(Long id, Long organizationId);

    List<Shift> findByOrganizationIdAndEmployeeIdAndDateBetween(Long organizationId, Long employeeId, LocalDate from, LocalDate to);

    /** Loaded, not bulk-deleted, so their breaks go with them. */
    List<Shift> findByEmployeeId(Long employeeId);
}
