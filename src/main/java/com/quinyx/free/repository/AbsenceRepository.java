package com.quinyx.free.repository;

import com.quinyx.free.model.Absence;
import com.quinyx.free.model.AbsenceStatus;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface AbsenceRepository extends JpaRepository<Absence, Long> {

    @EntityGraph(attributePaths = "employee")
    List<Absence> findByOrganizationIdOrderByStartDateDesc(Long organizationId);

    List<Absence> findByEmployeeIdOrderByStartDateDesc(Long employeeId);

    @EntityGraph(attributePaths = "employee")
    Optional<Absence> findByIdAndOrganizationId(Long id, Long organizationId);

    /** Absences with this status that touch the period from–to. */
    List<Absence> findByOrganizationIdAndStatusAndStartDateLessThanEqualAndEndDateGreaterThanEqual(
            Long organizationId, AbsenceStatus status, java.time.LocalDate to, java.time.LocalDate from);

    @EntityGraph(attributePaths = "employee")
    List<Absence> findByOrganizationIdAndStatusOrderByStartDateAsc(Long organizationId, AbsenceStatus status);

    long countByOrganizationIdAndStatus(Long organizationId, AbsenceStatus status);

    /** Rows of [employee id, number of pending requests]. */
    @Query("select a.employee.id, count(a) from Absence a "
            + "where a.organization.id = :organizationId and a.status = com.quinyx.free.model.AbsenceStatus.PENDING "
            + "group by a.employee.id")
    List<Object[]> countPendingByEmployee(Long organizationId);

    /** Loaded, not bulk-deleted, so their absorbed work goes with them. */
    List<Absence> findByEmployeeId(Long employeeId);

    /** One employee's absences with this status that touch the period from–to. */
    List<Absence> findByEmployeeIdAndStatusAndStartDateLessThanEqualAndEndDateGreaterThanEqual(
            Long employeeId, AbsenceStatus status, java.time.LocalDate to, java.time.LocalDate from);
}
