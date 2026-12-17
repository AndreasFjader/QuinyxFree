package com.quinyx.free.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/**
 * One shift for one employee on one day. An end time at or before the start time means the shift ends the next day.
 * An employee can have several shifts a day, as long as they don't overlap (checked in ScheduleService).
 */
@Entity
@Table(name = "shifts", indexes = {
        @Index(name = "idx_shifts_org_date", columnList = "organization_id,shift_date"),
        @Index(name = "idx_shifts_employee_date", columnList = "employee_id,shift_date")})
@Getter
@Setter
@NoArgsConstructor
public class Shift {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "organization_id", nullable = false)
    private Organization organization;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "employee_id", nullable = false)
    private AppUser employee;

    @Column(name = "shift_date", nullable = false)
    private LocalDate date;

    @Column(name = "start_time", nullable = false)
    private LocalTime start;

    @Column(name = "end_time", nullable = false)
    private LocalTime end;

    @Column(nullable = false, length = 80)
    private String title;

    @Column(nullable = false, length = 10)
    private String tint;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "shift_breaks", joinColumns = @JoinColumn(name = "shift_id"))
    @OrderColumn(name = "position")
    private List<ShiftBreak> breaks = new ArrayList<>();

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt = LocalDateTime.now();
}
