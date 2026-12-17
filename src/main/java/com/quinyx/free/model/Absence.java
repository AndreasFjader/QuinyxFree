package com.quinyx.free.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

/** A whole-day absence for one employee, requested by them or added by a manager. */
@Entity
@Table(name = "absences", indexes = {
        @Index(name = "idx_absences_org_status", columnList = "organization_id,status"),
        @Index(name = "idx_absences_employee", columnList = "employee_id")})
@Getter
@Setter
@NoArgsConstructor
public class Absence {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "organization_id", nullable = false)
    private Organization organization;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "employee_id", nullable = false)
    private AppUser employee;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AbsenceType type;

    @Column(nullable = false)
    private LocalDate startDate;

    @Column(nullable = false)
    private LocalDate endDate;

    @Column(length = 500)
    private String comment;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AbsenceStatus status;

    /** Names, not links, so removing a user never breaks the history. */
    @Column(nullable = false, length = 170)
    private String requestedByName;

    @Column(length = 170)
    private String decidedByName;

    private LocalDateTime decidedAt;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    public long getDays() {
        return ChronoUnit.DAYS.between(startDate, endDate) + 1;
    }

    public boolean isPending() {
        return status == AbsenceStatus.PENDING;
    }
}
