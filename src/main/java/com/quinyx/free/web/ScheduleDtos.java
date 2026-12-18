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

    /** Shift time an absence took over. */
    public record AbsorbedDto(LocalDate date, String title, String start, String end, int breakMinutes) {}

    /**
     * One day of an absence. Pending ones are shown to managers and to the person who asked. start and end are null for
     * a whole-day absence; a part-day one (added from the schedule) has its times and the shift time it absorbed.
     */
    public record AbsenceDto(Long id, Long employeeId, LocalDate date, String type, String label, boolean pending,
                             String start, String end, List<AbsorbedDto> absorbed) {}

    /** A request waiting for a manager, whatever its dates: the bell on the person's row lists these. */
    public record RequestDto(Long id, Long employeeId, String type, String label, LocalDate startDate, LocalDate endDate,
                             long days, String comment, String requestedByName, java.time.LocalDateTime requestedAt) {}

    /** A part-day absence added from the schedule. type is SICK, VACATION or OTHER. */
    public record SaveAbsenceRequest(Long employeeId, LocalDate date, String type, String start, String end) {}

    /**
     * What happened to the shifts the absence overlapped. When an absence is edited, the time it had absorbed goes back
     * first: shiftsRestored counts those pieces.
     */
    public record SaveAbsenceResponse(AbsenceDto absence, int shiftsRemoved, int shiftsShortened, int shiftsSplit,
                                      int shiftsRestored) {}

    /** Everything the schedule page needs for the days from–to (inclusive). */
    public record ScheduleDto(LocalDate from, LocalDate to, LocalDate today, boolean canEdit, List<EmployeeDto> employees,
                          List<ShiftDto> shifts, List<AbsenceDto> absences, List<TemplateDto> templates,
                          List<Long> recentTemplateIds, List<RequestDto> requests, List<AbsenceTypeDto> absenceTypes) {}

    /** The fixed absence types: Sickness, Vacation, Other (Other needs a comment). */
    public record AbsenceTypeDto(String name, String label, boolean commentRequired) {}

    /** Create (id null) or update a shift. A title that matches no template creates one. */
    public record SaveShiftRequest(Long id, Long employeeId, LocalDate date, String start, String end, String title,
                                   List<BreakDto> breaks) {}

    public record SaveShiftResponse(ShiftDto shift, TemplateDto template, boolean templateCreated) {}

    /**
     * Copy the shifts of one week (from, any day in it) to another (to), and optionally the weeks after it.
     * replace: first remove the shifts already planned for these people in the target weeks.
     * dryRun: only work out what would happen, for the dialog's preview.
     */
    public record CopyWeekRequest(LocalDate from, LocalDate to, Integer weeks, List<Long> employeeIds,
                                  boolean replace, boolean dryRun) {}

    /** What a copy did (or would do). skipped holds one plain sentence per shift left out. */
    public record CopyWeekResult(int copied, int removed, List<String> skipped, LocalDate firstTarget) {}
}
