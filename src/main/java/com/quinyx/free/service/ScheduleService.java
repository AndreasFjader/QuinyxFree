package com.quinyx.free.service;

import com.quinyx.free.model.*;
import com.quinyx.free.repository.*;
import com.quinyx.free.security.AppUserPrincipal;
import com.quinyx.free.web.ScheduleDtos.*;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

@Service
@RequiredArgsConstructor
public class ScheduleService {

    private static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm");

    private final ShiftRepository shiftRepository;
    private final ShiftTemplateRepository templateRepository;
    private final AbsenceRepository absenceRepository;
    private final AppUserRepository userRepository;
    private final OrganizationRepository organizationRepository;
    private final UserService userService;

    public static LocalDate mondayOf(LocalDate day) {
        return day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    /** The longest period the schedule page loads at once: a month view shows up to six weeks. */
    public static final int MAX_RANGE_DAYS = 42;

    /** Loads shifts, absences, open requests and templates for the days from–to (inclusive). */
    @Transactional(readOnly = true)
    public ScheduleDto range(AppUserPrincipal currentUser, LocalDate from, LocalDate to) {
        if (to.isBefore(from)) throw new IllegalArgumentException("The last day can't be before the first day");
        if (from.plusDays(MAX_RANGE_DAYS).isBefore(to.plusDays(1))) {
            throw new IllegalArgumentException("Load at most " + MAX_RANGE_DAYS + " days at a time");
        }
        Long org = currentUser.organizationId();

        List<AppUser> users = userService.listUsers(currentUser);
        List<EmployeeDto> employees = new ArrayList<>();
        for (int i = 0; i < users.size(); i++) {
            AppUser u = users.get(i);
            employees.add(new EmployeeDto(u.getId(), u.getFullName(), initials(u), u.getRole().getLabel(),
                    ShiftTemplate.TINTS[i % ShiftTemplate.TINTS.length]));
        }

        List<ShiftDto> shifts = shiftRepository.findByOrganizationIdAndDateBetweenOrderByDateAscStartAsc(org, from, to)
                .stream().map(ScheduleService::toDto).toList();

        // Approved absences for everyone; pending ones only for managers, or an employee's own.
        boolean manager = currentUser.role() != Role.USER;
        List<AbsenceDto> absences = new ArrayList<>();
        for (AbsenceStatus status : List.of(AbsenceStatus.APPROVED, AbsenceStatus.PENDING)) {
            for (Absence a : absenceRepository.findByOrganizationIdAndStatusAndStartDateLessThanEqualAndEndDateGreaterThanEqual(
                    org, status, to, from)) {
                boolean pending = status == AbsenceStatus.PENDING;
                if (pending && !manager && !a.getEmployee().getId().equals(currentUser.userId())) continue;
                for (LocalDate d = max(a.getStartDate(), from); !d.isAfter(min(a.getEndDate(), to)); d = d.plusDays(1)) {
                    absences.add(new AbsenceDto(a.getId(), a.getEmployee().getId(), d, a.getType().name(), a.getType().getLabel(), pending));
                }
            }
        }

        List<RequestDto> requests = absenceRepository.findByOrganizationIdAndStatusOrderByStartDateAsc(org, AbsenceStatus.PENDING)
                .stream()
                .filter(a -> manager || a.getEmployee().getId().equals(currentUser.userId()))
                .map(a -> new RequestDto(a.getId(), a.getEmployee().getId(), a.getType().name(), a.getType().getLabel(),
                        a.getStartDate(), a.getEndDate(), a.getDays(), a.getComment(), a.getRequestedByName(), a.getCreatedAt()))
                .toList();

        List<ShiftTemplate> templates = templateRepository.findByOrganizationIdOrderByTitleAsc(org);
        List<Long> recent = templates.stream()
                .filter(t -> t.getLastUsedAt() != null)
                .sorted(Comparator.comparing(ShiftTemplate::getLastUsedAt).reversed())
                .map(ShiftTemplate::getId).limit(4).toList();

        return new ScheduleDto(from, to, LocalDate.now(), currentUser.role() != Role.USER, employees, shifts, absences,
                templates.stream().map(ScheduleService::toDto).toList(), recent, requests,
                Arrays.stream(AbsenceType.values()).map(t -> new AbsenceTypeDto(t.name(), t.getLabel(), t.isCommentRequired())).toList());
    }

    /**
     * Creates or updates a shift. An employee can have several shifts a day, but not two at the same time.
     * A title that matches no template, ignoring case, is saved as a new template with this shift's times.
     */
    @Transactional
    public SaveShiftResponse save(AppUserPrincipal currentUser, SaveShiftRequest req) {
        requireManager(currentUser);
        Long org = currentUser.organizationId();
        String title = req.title() == null ? "" : req.title().trim();
        if (title.isEmpty()) throw new IllegalArgumentException("Give the shift a title");
        if (title.length() > 80) throw new IllegalArgumentException("Keep the title under 80 characters");
        if (req.date() == null) throw new IllegalArgumentException("Choose a date");
        LocalTime start = time(req.start(), "start");
        LocalTime end = time(req.end(), "end");
        if (start.equals(end)) throw new IllegalArgumentException("The shift must end at a different time than it starts");
        List<ShiftBreak> breaks = checkBreaks(start, end, req.breaks() == null ? List.of() : req.breaks());

        AppUser employee = userRepository.findByIdAndOrganizationId(req.employeeId(), org)
                .orElseThrow(() -> new IllegalArgumentException("Choose someone in your organisation"));

        Shift shift = req.id() == null ? new Shift()
                : shiftRepository.findByIdAndOrganizationId(req.id(), org)
                        .orElseThrow(() -> new AccessDeniedException("Shift not found in your organisation"));

        // Minutes from midnight on the shift's date; overnight shifts run past 1440. The days either side are checked
        // too, so a night shift can't overlap the next morning's.
        long s = start.toSecondOfDay() / 60, e = end.toSecondOfDay() / 60 + (end.isAfter(start) ? 0 : 1440);
        for (Shift other : shiftRepository.findByOrganizationIdAndEmployeeIdAndDateBetween(
                org, employee.getId(), req.date().minusDays(1), req.date().plusDays(1))) {
            if (other.getId().equals(shift.getId())) continue;
            long offset = ChronoUnit.DAYS.between(req.date(), other.getDate()) * 1440;
            long os = offset + other.getStart().toSecondOfDay() / 60;
            long oe = offset + other.getEnd().toSecondOfDay() / 60 + (other.getEnd().isAfter(other.getStart()) ? 0 : 1440);
            if (s < oe && os < e) {
                throw new IllegalArgumentException(employee.getFullName() + " already works " + other.getTitle() + " "
                        + other.getStart().format(HM) + "–" + other.getEnd().format(HM)
                        + (other.getDate().equals(req.date()) ? "" : " on " + other.getDate())
                        + ". Shifts for the same person can't overlap.");
            }
        }

        boolean created = false;
        ShiftTemplate template = templateRepository.findFirstByOrganizationIdAndTitleIgnoreCase(org, title).orElse(null);
        if (template == null) {
            template = new ShiftTemplate();
            template.setOrganization(organizationRepository.getReferenceById(org));
            template.setTitle(title);
            template.setStart(start);
            template.setEnd(end);
            template.setTint(ShiftTemplate.TINTS[(int) (templateRepository.countByOrganizationId(org) % ShiftTemplate.TINTS.length)]);
            template.getBreaks().addAll(copy(breaks));
            created = true;
        }
        template.setLastUsedAt(LocalDateTime.now());
        template = templateRepository.save(template);

        shift.setOrganization(organizationRepository.getReferenceById(org));
        shift.setEmployee(employee);
        shift.setDate(req.date());
        shift.setStart(start);
        shift.setEnd(end);
        shift.setTitle(template.getTitle());
        shift.setTint(template.getTint());
        shift.getBreaks().clear();
        shift.getBreaks().addAll(breaks);
        shift = shiftRepository.save(shift);
        return new SaveShiftResponse(toDto(shift), toDto(template), created);
    }

    /** Saves new times and breaks to a template, from the dialog's "Update template" button. Shifts already planned keep theirs. */
    @Transactional
    public TemplateDto updateTemplate(AppUserPrincipal currentUser, Long templateId, UpdateTemplateRequest req) {
        requireManager(currentUser);
        ShiftTemplate template = templateRepository.findByIdAndOrganizationId(templateId, currentUser.organizationId())
                .orElseThrow(() -> new AccessDeniedException("Template not found in your organisation"));
        LocalTime start = time(req.start(), "start");
        LocalTime end = time(req.end(), "end");
        if (start.equals(end)) throw new IllegalArgumentException("The shift must end at a different time than it starts");
        List<ShiftBreak> breaks = checkBreaks(start, end, req.breaks() == null ? List.of() : req.breaks());
        template.setStart(start);
        template.setEnd(end);
        template.getBreaks().clear();
        template.getBreaks().addAll(breaks);
        return toDto(templateRepository.save(template));
    }

    private static List<ShiftBreak> copy(List<ShiftBreak> breaks) {
        return breaks.stream().map(b -> new ShiftBreak(b.getStart(), b.getEnd())).toList();
    }

    @Transactional
    public void delete(AppUserPrincipal currentUser, Long shiftId) {
        requireManager(currentUser);
        Shift shift = shiftRepository.findByIdAndOrganizationId(shiftId, currentUser.organizationId())
                .orElseThrow(() -> new AccessDeniedException("Shift not found in your organisation"));
        shiftRepository.delete(shift);
    }

    /** The shifts from–to as CSV, one row per shift, for spreadsheets or payroll elsewhere. */
    @Transactional(readOnly = true)
    public String exportCsv(AppUserPrincipal currentUser, LocalDate from, LocalDate to) {
        StringBuilder csv = new StringBuilder("Date,Weekday,Employee,Shift,Start,End,Break minutes,Paid hours\n");
        for (Shift s : shiftRepository.findByOrganizationIdAndDateBetweenOrderByDateAscStartAsc(
                currentUser.organizationId(), from, to)) {
            long breakMin = s.getBreaks().stream().mapToLong(b -> minutesBetween(b.getStart(), b.getEnd())).sum();
            double paid = (minutesBetween(s.getStart(), s.getEnd()) - breakMin) / 60.0;
            csv.append(s.getDate()).append(',')
                    .append(s.getDate().getDayOfWeek().getDisplayName(java.time.format.TextStyle.SHORT, Locale.ENGLISH)).append(',')
                    .append(cell(s.getEmployee().getFullName())).append(',')
                    .append(cell(s.getTitle())).append(',')
                    .append(HM.format(s.getStart())).append(',')
                    .append(HM.format(s.getEnd())).append(',')
                    .append(breakMin).append(',')
                    .append(String.format(Locale.ROOT, "%.2f", paid)).append('\n');
        }
        return csv.toString();
    }

    /** Breaks must have both times, sit inside the shift, end after they start and not overlap. */
    private static List<ShiftBreak> checkBreaks(LocalTime start, LocalTime end, List<BreakDto> input) {
        long length = minutesBetween(start, end);
        List<long[]> spans = new ArrayList<>();
        List<ShiftBreak> out = new ArrayList<>();
        for (BreakDto b : input) {
            LocalTime bs = time(b.start(), "break start");
            LocalTime be = time(b.end(), "break end");
            long s = Math.floorMod(Duration.between(start, bs).toMinutes(), 1440);
            long e = Math.floorMod(Duration.between(start, be).toMinutes(), 1440);
            if (e == 0 && !be.equals(start)) e = 1440;
            if (s >= length || e > length) {
                throw new IllegalArgumentException("Breaks must be within the shift (" + HM.format(start) + "–" + HM.format(end) + ")");
            }
            if (e <= s) throw new IllegalArgumentException("A break must end after it starts");
            for (long[] o : spans) {
                if (s < o[1] && o[0] < e) throw new IllegalArgumentException("Breaks can't overlap");
            }
            spans.add(new long[]{s, e});
            out.add(new ShiftBreak(bs, be));
        }
        return out;
    }

    static long minutesBetween(LocalTime a, LocalTime b) {
        long d = Duration.between(a, b).toMinutes();
        return d <= 0 ? d + 1440 : d;
    }

    private static LocalTime time(String value, String what) {
        try {
            return LocalTime.parse(value == null ? "" : value.trim(), HM);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("Add a " + what + " time");
        }
    }

    private static String cell(String v) {
        return (v.contains(",") || v.contains("\"") || v.contains("\n")) ? "\"" + v.replace("\"", "\"\"") + "\"" : v;
    }

    private static String initials(AppUser u) {
        return (u.getFirstName().substring(0, 1) + u.getLastName().substring(0, 1)).toUpperCase(Locale.ROOT);
    }

    private static ShiftDto toDto(Shift s) {
        return new ShiftDto(s.getId(), s.getEmployee().getId(), s.getDate(), HM.format(s.getStart()), HM.format(s.getEnd()),
                s.getTitle(), s.getTint(),
                s.getBreaks().stream().map(b -> new BreakDto(HM.format(b.getStart()), HM.format(b.getEnd()))).toList());
    }

    private static TemplateDto toDto(ShiftTemplate t) {
        return new TemplateDto(t.getId(), t.getTitle(), HM.format(t.getStart()), HM.format(t.getEnd()), t.getTint(),
                t.getBreaks().stream().map(b -> new BreakDto(HM.format(b.getStart()), HM.format(b.getEnd()))).toList());
    }

    private static LocalDate max(LocalDate a, LocalDate b) { return a.isAfter(b) ? a : b; }

    private static LocalDate min(LocalDate a, LocalDate b) { return a.isBefore(b) ? a : b; }

    private static void requireManager(AppUserPrincipal currentUser) {
        if (currentUser.role() == Role.USER) {
            throw new AccessDeniedException("Only managers and admins can change the schedule");
        }
    }
}
