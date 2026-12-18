package com.quinyx.free.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * An absence for one employee, requested by them or added by a manager. Usually whole days (startDate–endDate);
 * one added from the schedule can be part of a day instead: startTime–endTime on startDate, where an end at or before
 * the start means it ends the next day.
 */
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

    /** Both set for a part-day absence; both null for whole days. */
    private LocalTime startTime;

    private LocalTime endTime;

    /** Shift time this absence took over when it was added. */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "absence_absorbed_work", joinColumns = @JoinColumn(name = "absence_id"))
    @OrderColumn(name = "position")
    private List<AbsorbedWork> absorbedWork = new ArrayList<>();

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

    public boolean isPartDay() {
        return startTime != null && endTime != null;
    }

    /** "10:00–12:00" for a part-day absence, otherwise null. */
    public String getTimeText() {
        return isPartDay() ? startTime + "–" + endTime : null;
    }

    public boolean isPending() {
        return status == AbsenceStatus.PENDING;
    }
}
