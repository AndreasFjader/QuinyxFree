package com.quinyx.free.web;

import java.time.LocalDate;
import java.util.List;

/** JSON shapes for the schedule page. Times are "HH:mm" strings. */
public final class ScheduleDtos {

    private ScheduleDtos() {}

    public record BreakDto(String start, String end) {}

    public record ShiftDto(Long id, Long employeeId, LocalDate date, String start, String end, String title,
                           String tint, List<BreakDto> breaks) {}

    public record TemplateDto(Long id, String title, String start, String end, String tint, List<BreakDto> breaks) {}

    /** New times and breaks for an existing template; its title and colour stay. */
    public record UpdateTemplateRequest(String start, String end, List<BreakDto> breaks) {}

    public record EmployeeDto(Long id, String name, String initials, String role, String tint) {}

    /** One day of an absence. Pending ones are shown to managers and to the person who asked. */
    public record AbsenceDto(Long id, Long employeeId, LocalDate date, String type, String label, boolean pending) {}

    /** A request waiting for a manager, whatever its dates: the bell on the person's row lists these. */
    public record RequestDto(Long id, Long employeeId, String type, String label, LocalDate startDate, LocalDate endDate,
                             long days, String comment, String requestedByName, java.time.LocalDateTime requestedAt) {}

    /** Everything the schedule page needs for the days from–to (inclusive). */
    public record ScheduleDto(LocalDate from, LocalDate to, LocalDate today, boolean canEdit, List<EmployeeDto> employees,
                          List<ShiftDto> shifts, List<AbsenceDto> absences, List<TemplateDto> templates,
                          List<Long> recentTemplateIds, List<RequestDto> requests, List<AbsenceTypeDto> absenceTypes) {}

    /** The fixed absence types: Sick, Vacation, Other (Other needs a comment). */
    public record AbsenceTypeDto(String name, String label, boolean commentRequired) {}

    /** Create (id null) or update a shift. A title that matches no template creates one. */
    public record SaveShiftRequest(Long id, Long employeeId, LocalDate date, String start, String end, String title,
                                   List<BreakDto> breaks) {}

    public record SaveShiftResponse(ShiftDto shift, TemplateDto template, boolean templateCreated) {}
}
