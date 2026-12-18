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

    // Working-time rules for shifts (absences don't follow them). Minutes.
    static final int MAX_SHIFT = 12 * 60;
    static final int MIN_DAILY_REST = 11 * 60;
    static final int MIN_WEEKLY_REST = 35 * 60;
    static final int MIN_BREAK = 15;
    static final int MAX_BREAK = 60;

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
                if (a.isPartDay()) {
                    if (!a.getStartDate().isBefore(from) && !a.getStartDate().isAfter(to)) absences.add(toDto(a, a.getStartDate()));
                    continue;
                }
                for (LocalDate d = max(a.getStartDate(), from); !d.isAfter(min(a.getEndDate(), to)); d = d.plusDays(1)) {
                    absences.add(toDto(a, d));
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
        if (minutesBetween(start, end) > MAX_SHIFT) {
            throw new IllegalArgumentException("A shift can be at most 12 hours (this one is " + hours(minutesBetween(start, end)) + ")");
        }
        for (ShiftBreak b : breaks) {
            long len = minutesBetween(b.getStart(), b.getEnd());
            if (len < MIN_BREAK || len > MAX_BREAK) {
                throw new IllegalArgumentException("Breaks must be 15–60 minutes (" + b.getStart().format(HM) + "–"
                        + b.getEnd().format(HM) + " is " + len + " min)");
            }
        }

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

        checkRest(org, employee, shift.getId(), req.date(), s, e);

        for (Absence away : absenceRepository.findByEmployeeIdAndStatusAndStartDateLessThanEqualAndEndDateGreaterThanEqual(
                employee.getId(), AbsenceStatus.APPROVED, req.date().plusDays(1), req.date().minusDays(1))) {
            if (!away.isPartDay()) continue;  // whole-day absences only warn in the dialog
            long[] r = span(away.getStartDate(), away.getStartTime(), away.getEndTime(), req.date());
            if (s < r[1] && r[0] < e) {
                throw new IllegalArgumentException(employee.getFullName() + " is away " + describe(away, req.date())
                        + ". Shifts can't overlap an absence.");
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

    /**
     * Adds an approved part-day absence from the schedule. Shift time it overlaps is absorbed into it: a shift it fully
     * covers is removed, one it covers in part is shortened, or split in two when the absence falls in the middle.
     * The absorbed time is kept on the absence, so being away from planned work stays distinct from plain time off.
     */
    @Transactional
    public SaveAbsenceResponse addAbsence(AppUserPrincipal currentUser, SaveAbsenceRequest req) {
        requireManager(currentUser);
        Absence absence = new Absence();
        absence.setOrganization(organizationRepository.getReferenceById(currentUser.organizationId()));
        absence.setStatus(AbsenceStatus.APPROVED);
        absence.setRequestedByName(currentUser.fullName());
        return apply(currentUser, absence, req, 0);
    }

    /**
     * Changes a part-day absence: the shift time it absorbed goes back first, then the new times absorb again. Saving it
     * unchanged therefore leaves the schedule as it was.
     */
    @Transactional
    public SaveAbsenceResponse updateAbsence(AppUserPrincipal currentUser, Long absenceId, SaveAbsenceRequest req) {
        requireManager(currentUser);
        Absence absence = editableAbsence(currentUser, absenceId);
        int restored = restoreAbsorbed(absence);
        return apply(currentUser, absence, req, restored);
    }

    /** Deletes a part-day absence and gives the shift time it absorbed back. Returns how many shifts got time back. */
    @Transactional
    public int deleteAbsence(AppUserPrincipal currentUser, Long absenceId) {
        requireManager(currentUser);
        Absence absence = editableAbsence(currentUser, absenceId);
        int restored = restoreAbsorbed(absence);
        absenceRepository.delete(absence);
        return restored;
    }

    private Absence editableAbsence(AppUserPrincipal currentUser, Long absenceId) {
        Absence absence = absenceRepository.findByIdAndOrganizationId(absenceId, currentUser.organizationId())
                .orElseThrow(() -> new AccessDeniedException("Absence not found in your organisation"));
        if (!absence.isPartDay() || absence.getStatus() != AbsenceStatus.APPROVED) {
            throw new IllegalArgumentException("Only part-day absences added from the schedule can be changed here");
        }
        return absence;
    }

    /** Validates the request, fills in the absence and absorbs the shift time it covers. */
    private SaveAbsenceResponse apply(AppUserPrincipal currentUser, Absence absence, SaveAbsenceRequest req, int restored) {
        Long org = currentUser.organizationId();
        AbsenceType type;
        try {
            type = AbsenceType.valueOf(req.type() == null ? "" : req.type());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Choose a reason");
        }
        if (req.date() == null) throw new IllegalArgumentException("Choose a date");
        LocalTime start = time(req.start(), "start");
        LocalTime end = time(req.end(), "end");
        if (start.equals(end)) throw new IllegalArgumentException("The absence must end at a different time than it starts");
        AppUser employee = userRepository.findByIdAndOrganizationId(req.employeeId(), org)
                .orElseThrow(() -> new IllegalArgumentException("Choose someone in your organisation"));
        LocalDate date = req.date();
        long[] me = span(date, start, end, date);

        for (Absence other : absenceRepository.findByEmployeeIdAndStatusAndStartDateLessThanEqualAndEndDateGreaterThanEqual(
                employee.getId(), AbsenceStatus.APPROVED, date.plusDays(1), date.minusDays(1))) {
            if (other.getId().equals(absence.getId())) continue;
            long[] r = other.isPartDay() ? span(other.getStartDate(), other.getStartTime(), other.getEndTime(), date)
                    : new long[]{ChronoUnit.DAYS.between(date, other.getStartDate()) * 1440,
                                 (ChronoUnit.DAYS.between(date, other.getEndDate()) + 1) * 1440};
            if (me[0] < r[1] && r[0] < me[1]) {
                throw new IllegalArgumentException(employee.getFullName() + " is already away " + describe(other, date)
                        + ". Absences for the same person can't overlap.");
            }
        }

        absence.setEmployee(employee);
        absence.setType(type);
        absence.setStartDate(date);
        absence.setEndDate(end.isAfter(start) ? date : date.plusDays(1));
        absence.setStartTime(start);
        absence.setEndTime(end);
        absence.setDecidedByName(currentUser.fullName());
        absence.setDecidedAt(LocalDateTime.now());

        int removed = 0, shortened = 0, split = 0;
        List<Shift> shifts = new ArrayList<>(shiftRepository.findByOrganizationIdAndEmployeeIdAndDateBetween(
                org, employee.getId(), date.minusDays(1), date.plusDays(1)));
        shifts.sort(Comparator.comparing(Shift::getDate).thenComparing(Shift::getStart));
        for (Shift shift : shifts) {
            long[] sh = span(shift.getDate(), shift.getStart(), shift.getEnd(), date);
            long cutFrom = Math.max(me[0], sh[0]), cutTo = Math.min(me[1], sh[1]);
            if (cutFrom >= cutTo) continue;

            List<long[]> breaks = absoluteBreaks(shift, sh[0]);
            List<long[]> parts = new ArrayList<>();
            if (sh[0] < cutFrom) parts.add(new long[]{sh[0], cutFrom});
            if (cutTo < sh[1]) parts.add(new long[]{cutTo, sh[1]});

            // A break stays with a remaining part only if it lies strictly inside it. The others leave the shift and
            // are kept with the absorbed time, so deleting the absence can put them back.
            int breakInside = 0;
            List<String> leftBreaks = new ArrayList<>();
            for (long[] b : breaks) {
                breakInside += (int) Math.max(0, Math.min(b[1], cutTo) - Math.max(b[0], cutFrom));
                if (parts.stream().noneMatch(p -> keeps(p, b))) leftBreaks.add(HM.format(clock(b[0])) + "-" + HM.format(clock(b[1])));
            }
            absence.getAbsorbedWork().add(new AbsorbedWork(shift.getDate(), shift.getTitle(), clock(cutFrom), clock(cutTo),
                    breakInside, leftBreaks.isEmpty() ? null : String.join(",", leftBreaks)));

            if (parts.isEmpty()) {
                shiftRepository.delete(shift);
                removed++;
                continue;
            }
            reshape(shift, parts.get(0), breaks, date);
            shiftRepository.save(shift);
            if (parts.size() == 2) {
                Shift rest = new Shift();
                rest.setOrganization(shift.getOrganization());
                rest.setEmployee(employee);
                rest.setTitle(shift.getTitle());
                rest.setTint(shift.getTint());
                reshape(rest, parts.get(1), breaks, date);
                shiftRepository.save(rest);
                split++;
            } else {
                shortened++;
            }
        }
        absence = absenceRepository.save(absence);
        return new SaveAbsenceResponse(toDto(absence, date), removed, shortened, split, restored);
    }

    /**
     * Puts the shift time an absence absorbed back on the schedule. Each piece rejoins the parts of the shift it was
     * cut from (same title, touching it) or, if they are gone, comes back as a shift of its own, with its breaks.
     * Returns the number of pieces put back.
     */
    private int restoreAbsorbed(Absence absence) {
        LocalDate day = absence.getStartDate();
        long[] me = span(day, absence.getStartTime(), absence.getEndTime(), day);
        Long org = absence.getOrganization().getId();
        AppUser employee = absence.getEmployee();
        int restored = 0;
        for (AbsorbedWork w : absence.getAbsorbedWork()) {
            // The piece lies inside the absence, which fixes which day its clock times are on.
            long s = w.getStart().toSecondOfDay() / 60;
            if (s < me[0]) s += 1440;
            long e = s + minutesBetween(w.getStart(), w.getEnd());

            Shift left = null, right = null;
            for (Shift x : shiftRepository.findByOrganizationIdAndEmployeeIdAndDateBetween(
                    org, employee.getId(), day.minusDays(1), day.plusDays(2))) {
                if (!x.getTitle().equals(w.getShiftTitle())) continue;
                long[] r = span(x.getDate(), x.getStart(), x.getEnd(), day);
                if (r[1] == s) left = x;
                if (r[0] == e) right = x;
            }
            long from = left != null ? span(left.getDate(), left.getStart(), left.getEnd(), day)[0] : s;
            long to = right != null ? span(right.getDate(), right.getStart(), right.getEnd(), day)[1] : e;
            if (to - from >= 1440) to = from + 1439;  // can't happen for a shift that was whole, but stay valid

            List<long[]> breaks = new ArrayList<>();
            if (left != null) breaks.addAll(absoluteBreaks(left, from));
            if (right != null) breaks.addAll(absoluteBreaks(right, span(right.getDate(), right.getStart(), right.getEnd(), day)[0]));
            if (w.getBreaks() != null) {
                for (String b : w.getBreaks().split(",")) {
                    LocalTime bs = LocalTime.parse(b.substring(0, 5)), be = LocalTime.parse(b.substring(6, 11));
                    long start = from + Math.floorMod(bs.toSecondOfDay() / 60 - from, 1440);
                    breaks.add(new long[]{start, start + minutesBetween(bs, be)});
                }
            }

            Shift target = left != null ? left : right != null ? right : new Shift();
            if (left != null && right != null) shiftRepository.delete(right);
            if (target.getId() == null) {
                target.setOrganization(absence.getOrganization());
                target.setEmployee(employee);
                target.setTitle(w.getShiftTitle());
                target.setTint(templateRepository.findFirstByOrganizationIdAndTitleIgnoreCase(org, w.getShiftTitle())
                        .map(ShiftTemplate::getTint).orElse(ShiftTemplate.TINTS[0]));
            }
            target.setDate(day.plusDays(Math.floorDiv(from, 1440)));
            target.setStart(clock(from));
            target.setEnd(clock(to));
            target.getBreaks().clear();
            breaks.sort(Comparator.comparingLong(b -> b[0]));
            long lastEnd = Long.MIN_VALUE;
            for (long[] b : breaks) {
                if (b[0] < lastEnd) continue;  // overlapping
                if (b[0] <= from || b[1] >= to) {
                    // Reaches past the shift back on the schedule, into time another absence still holds: that absence
                    // keeps it, so it comes back when that one goes too.
                    handOver(absence, w.getShiftTitle(), b, from, to, day);
                    continue;
                }
                target.getBreaks().add(new ShiftBreak(clock(b[0]), clock(b[1])));
                lastEnd = b[1];
            }
            shiftRepository.save(target);
            restored++;
        }
        absence.getAbsorbedWork().clear();
        return restored;
    }

    /**
     * Gives a break that doesn't fit a restored shift ({@code from}–{@code to}, minutes from midnight on {@code day}) to
     * the employee's other part-day absence whose absorbed piece of the same shift starts where the shift now ends, or
     * ends where it now starts. Without such a neighbour the break is dropped, as it lies outside the shift.
     */
    private void handOver(Absence restoring, String title, long[] b, long from, long to, LocalDate day) {
        boolean atEnd = b[0] <= to && b[1] >= to, atStart = b[0] <= from && b[1] >= from;  // touches or crosses that edge
        if (!atEnd && !atStart) return;
        for (Absence other : absenceRepository.findByEmployeeIdAndStatusAndStartDateLessThanEqualAndEndDateGreaterThanEqual(
                restoring.getEmployee().getId(), AbsenceStatus.APPROVED, day.plusDays(2), day.minusDays(2))) {
            if (other.getId().equals(restoring.getId()) || !other.isPartDay()) continue;
            long[] me = span(other.getStartDate(), other.getStartTime(), other.getEndTime(), day);
            for (AbsorbedWork w : other.getAbsorbedWork()) {
                if (!w.getShiftTitle().equals(title)) continue;
                long s = ChronoUnit.DAYS.between(day, other.getStartDate()) * 1440 + w.getStart().toSecondOfDay() / 60;
                if (s < me[0]) s += 1440;
                long e = s + minutesBetween(w.getStart(), w.getEnd());
                if ((atEnd && s == to) || (atStart && e == from)) {
                    String text = HM.format(clock(b[0])) + "-" + HM.format(clock(b[1]));
                    w.setBreaks(w.getBreaks() == null ? text : w.getBreaks() + "," + text);
                    w.setBreakMinutes(w.getBreakMinutes() + (int) Math.max(0, Math.min(b[1], e) - Math.max(b[0], s)));
                    absenceRepository.save(other);
                    return;
                }
            }
        }
    }

    /** A shift's breaks as minutes on the same scale as {@code shiftStart}, the shift's start. */
    private static List<long[]> absoluteBreaks(Shift shift, long shiftStart) {
        List<long[]> out = new ArrayList<>();
        for (ShiftBreak b : shift.getBreaks()) {
            long bs = shiftStart + Math.floorMod(Duration.between(shift.getStart(), b.getStart()).toMinutes(), 1440);
            long be = shiftStart + Math.floorMod(Duration.between(shift.getStart(), b.getEnd()).toMinutes(), 1440);
            if (be <= bs) be += 1440;
            out.add(new long[]{bs, be});
        }
        return out;
    }

    /** Whether a remaining part keeps a break: only one strictly inside it, so the shift doesn't start or end on a break. */
    private static boolean keeps(long[] part, long[] b) {
        return b[0] > part[0] && b[1] < part[1];
    }

    /** Gives a shift the times of one remaining part (minutes from midnight on {@code day}) and the breaks it keeps. */
    private static void reshape(Shift shift, long[] part, List<long[]> breaks, LocalDate day) {
        shift.setDate(day.plusDays(Math.floorDiv(part[0], 1440)));
        shift.setStart(clock(part[0]));
        shift.setEnd(clock(part[1]));
        shift.getBreaks().clear();
        for (long[] b : breaks) {
            if (keeps(part, b)) shift.getBreaks().add(new ShiftBreak(clock(b[0]), clock(b[1])));
        }
    }

    /** start–end on {@code date} as minutes from midnight on {@code frame}; an end at or before the start is the next day. */
    private static long[] span(LocalDate date, LocalTime start, LocalTime end, LocalDate frame) {
        long s = ChronoUnit.DAYS.between(frame, date) * 1440 + start.toSecondOfDay() / 60;
        return new long[]{s, s + minutesBetween(start, end)};
    }

    private static LocalTime clock(long minutes) {
        return LocalTime.ofSecondOfDay(Math.floorMod(minutes, 1440) * 60);
    }

    /** "(sickness) all day on 2026-12-17" or "(vacation) 10:00–12:00", for error messages. */
    private static String describe(Absence a, LocalDate day) {
        String reason = "(" + a.getType().getLabel().toLowerCase(Locale.ROOT) + ")";
        if (!a.isPartDay()) {
            return reason + (a.getStartDate().equals(a.getEndDate()) ? " on " + a.getStartDate()
                    : " " + a.getStartDate() + " – " + a.getEndDate());
        }
        return reason + " " + HM.format(a.getStartTime()) + "–" + HM.format(a.getEndTime())
                + (a.getStartDate().equals(day) ? "" : " on " + a.getStartDate());
    }

    private static AbsenceDto toDto(Absence a, LocalDate day) {
        return new AbsenceDto(a.getId(), a.getEmployee().getId(), day, a.getType().name(), a.getType().getLabel(), a.isPending(),
                a.isPartDay() ? HM.format(a.getStartTime()) : null, a.isPartDay() ? HM.format(a.getEndTime()) : null,
                a.getAbsorbedWork().stream().map(w -> new AbsorbedDto(w.getShiftDate(), w.getShiftTitle(),
                        HM.format(w.getStart()), HM.format(w.getEnd()), w.getBreakMinutes())).toList());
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

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH);
    public static final int MAX_COPY_WEEKS = 8;

    /**
     * Copies a week's shifts, day for day, to another week and optionally the weeks after it. Breaks, titles and colours
     * come along. A shift is left out when the person is away that day (approved absence) or when it would overlap a
     * shift they already have; with replace, the shifts already planned for these people in the target weeks go first.
     */
    @Transactional
    public CopyWeekResult copyWeek(AppUserPrincipal currentUser, CopyWeekRequest req) {
        requireManager(currentUser);
        Long org = currentUser.organizationId();
        if (req.from() == null || req.to() == null) throw new IllegalArgumentException("Choose the week to copy from and the week to copy to");
        int weeks = req.weeks() == null ? 1 : req.weeks();
        if (weeks < 1 || weeks > MAX_COPY_WEEKS) throw new IllegalArgumentException("Copy to between 1 and " + MAX_COPY_WEEKS + " weeks");
        LocalDate from = mondayOf(req.from()), to = mondayOf(req.to());
        LocalDate lastTarget = to.plusWeeks(weeks).minusDays(1);
        if (!from.isBefore(to) && !from.isAfter(lastTarget)) throw new IllegalArgumentException("Copy to weeks other than the one you copy from");

        Set<Long> people = new HashSet<>();
        Map<Long, String> names = new HashMap<>();
        for (AppUser u : userService.listUsers(currentUser)) {
            names.put(u.getId(), u.getFullName());
            if (req.employeeIds() == null || req.employeeIds().contains(u.getId())) people.add(u.getId());
        }
        if (people.isEmpty()) throw new IllegalArgumentException("Choose at least one person");

        List<Shift> source = shiftRepository.findByOrganizationIdAndDateBetweenOrderByDateAscStartAsc(org, from, from.plusDays(6))
                .stream().filter(s -> people.contains(s.getEmployee().getId())).toList();

        // Everything already planned around the target weeks (a day either side, for overnight shifts), and who is away.
        List<Shift> existing = new ArrayList<>(shiftRepository.findByOrganizationIdAndDateBetweenOrderByDateAscStartAsc(
                org, to.minusDays(1), lastTarget.plusDays(1)));
        List<Shift> remove = Boolean.TRUE.equals(req.replace())
                ? existing.stream().filter(s -> people.contains(s.getEmployee().getId())
                        && !s.getDate().isBefore(to) && !s.getDate().isAfter(lastTarget)).toList()
                : List.of();
        existing.removeAll(remove);
        // Whole-day absences block the day; a part-day absence blocks only its hours.
        Set<String> away = new HashSet<>();
        Map<Long, List<Absence>> awayPart = new HashMap<>();
        for (Absence a : absenceRepository.findByOrganizationIdAndStatusAndStartDateLessThanEqualAndEndDateGreaterThanEqual(
                org, AbsenceStatus.APPROVED, lastTarget.plusDays(1), to.minusDays(1))) {
            if (a.isPartDay()) { awayPart.computeIfAbsent(a.getEmployee().getId(), k -> new ArrayList<>()).add(a); continue; }
            for (LocalDate d = a.getStartDate(); !d.isAfter(a.getEndDate()); d = d.plusDays(1)) away.add(a.getEmployee().getId() + "@" + d);
        }

        // Planned spans per person, in minutes from a fixed day, so overnight shifts compare correctly.
        Map<Long, List<long[]>> busy = new HashMap<>();
        Map<Long, List<Shift>> busyShift = new HashMap<>();
        for (Shift s : existing) {
            busy.computeIfAbsent(s.getEmployee().getId(), k -> new ArrayList<>()).add(span(s.getDate(), s.getStart(), s.getEnd(), to));
            busyShift.computeIfAbsent(s.getEmployee().getId(), k -> new ArrayList<>()).add(s);
        }

        List<Shift> create = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        for (int w = 0; w < weeks; w++) {
            long shiftDays = ChronoUnit.DAYS.between(from, to.plusWeeks(w));
            for (Shift s : source) {
                Long who = s.getEmployee().getId();
                LocalDate date = s.getDate().plusDays(shiftDays);
                String name = names.get(who).split(" ")[0];
                if (away.contains(who + "@" + date)) {
                    skipped.add(name + " is away " + DAY.format(date) + " — " + s.getTitle() + " not copied");
                    continue;
                }
                long[] mine = span(date, s.getStart(), s.getEnd(), to);
                Absence partly = awayPart.getOrDefault(who, List.of()).stream().filter(a -> {
                    long[] ab = span(a.getStartDate(), a.getStartTime(), a.getEndTime(), to);
                    return mine[0] < ab[1] && ab[0] < mine[1];
                }).findFirst().orElse(null);
                if (partly != null) {
                    skipped.add(name + " is away " + HM.format(partly.getStartTime()) + "–" + HM.format(partly.getEndTime()) + " on "
                            + DAY.format(partly.getStartDate()) + " — " + s.getTitle() + " " + DAY.format(date) + " not copied");
                    continue;
                }
                List<long[]> theirs = busy.computeIfAbsent(who, k -> new ArrayList<>());
                int clash = -1;
                for (int i = 0; i < theirs.size(); i++) if (mine[0] < theirs.get(i)[1] && theirs.get(i)[0] < mine[1]) { clash = i; break; }
                if (clash >= 0) {
                    Shift other = busyShift.get(who).get(clash);
                    boolean same = other.getTitle().equals(s.getTitle()) && other.getStart().equals(s.getStart())
                            && other.getEnd().equals(s.getEnd()) && other.getDate().equals(date);
                    skipped.add(same
                            ? name + " already has " + s.getTitle() + " " + HM.format(s.getStart()) + "–" + HM.format(s.getEnd()) + " on " + DAY.format(date)
                            : name + " already works " + other.getTitle() + " " + HM.format(other.getStart()) + "–" + HM.format(other.getEnd())
                                    + " on " + DAY.format(other.getDate()) + " — " + s.getTitle() + " " + DAY.format(date) + " not copied");
                    continue;
                }
                String rule = copyRuleProblem(s, date, busyShift.getOrDefault(who, List.of()));
                if (rule != null) {
                    skipped.add(name + " " + rule + " — " + s.getTitle() + " " + DAY.format(date) + " not copied");
                    continue;
                }
                Shift copy = new Shift();
                copy.setOrganization(s.getOrganization());
                copy.setEmployee(s.getEmployee());
                copy.setDate(date);
                copy.setStart(s.getStart());
                copy.setEnd(s.getEnd());
                copy.setTitle(s.getTitle());
                copy.setTint(s.getTint());
                copy.getBreaks().addAll(copy(s.getBreaks()));
                create.add(copy);
                theirs.add(mine);
                busyShift.computeIfAbsent(who, k -> new ArrayList<>()).add(copy);
            }
        }

        if (!Boolean.TRUE.equals(req.dryRun())) {
            shiftRepository.deleteAll(remove);
            shiftRepository.flush();
            shiftRepository.saveAll(create);
        }
        return new CopyWeekResult(create.size(), remove.size(), skipped, to);
    }

    /**
     * The working-time rules a single save checks (shift length, break length, 11 hours' daily rest, a 35-hour weekly
     * rest), applied to a copy against what the person already has planned, copies included. Null when it fits.
     */
    private static String copyRuleProblem(Shift src, LocalDate date, List<Shift> theirs) {
        if (minutesBetween(src.getStart(), src.getEnd()) > MAX_SHIFT) return "would work more than 12 hours";
        for (ShiftBreak b : src.getBreaks()) {
            long len = minutesBetween(b.getStart(), b.getEnd());
            if (len < MIN_BREAK || len > MAX_BREAK) return "has a break outside 15–60 minutes";
        }
        long[] me = span(date, src.getStart(), src.getEnd(), date);
        for (Shift o : theirs) {
            if (o.getDate().equals(date)) continue;
            long[] r = span(o.getDate(), o.getStart(), o.getEnd(), date);
            long gap = r[1] <= me[0] ? me[0] - r[1] : r[0] - me[1];
            if (gap >= 0 && gap < MIN_DAILY_REST) return "would get only " + hours(gap) + " rest " + (r[0] >= me[1] ? "before " : "after ") + o.getTitle() + " " + DAY.format(o.getDate());
        }
        LocalDate firstWeek = mondayOf(date), lastWeek = mondayOf(date.plusDays(me[1] > 1440 ? 1 : 0));
        for (LocalDate monday = firstWeek; !monday.isAfter(lastWeek); monday = monday.plusWeeks(1)) {
            List<long[]> work = new ArrayList<>();
            work.add(span(date, src.getStart(), src.getEnd(), monday));
            for (Shift o : theirs) work.add(span(o.getDate(), o.getStart(), o.getEnd(), monday));
            work.sort((a, b) -> Long.compare(a[0], b[0]));
            long week = 7 * 1440, free = 0, longest = 0;
            for (long[] w : work) {
                long ws = Math.max(0, w[0]), we = Math.min(week, w[1]);
                if (we <= ws) continue;
                longest = Math.max(longest, ws - free);
                free = Math.max(free, we);
            }
            longest = Math.max(longest, week - free);
            if (longest < MIN_WEEKLY_REST) return "would have no 35-hour rest in week " + monday.get(java.time.temporal.IsoFields.WEEK_OF_WEEK_BASED_YEAR);
        }
        return null;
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
        StringBuilder csv = new StringBuilder("Date,Weekday,Employee,Shift,Start,End,Breaks,Paid hours\n");
        for (Shift s : shiftRepository.findByOrganizationIdAndDateBetweenOrderByDateAscStartAsc(
                currentUser.organizationId(), from, to)) {
            long breakMin = s.getBreaks().stream().mapToLong(b -> minutesBetween(b.getStart(), b.getEnd())).sum();
            double paid = (minutesBetween(s.getStart(), s.getEnd()) - breakMin) / 60.0;
            // When each break is, in order from the shift's start: "10:00-10:15; 12:00-12:30".
            String breaks = s.getBreaks().stream()
                    .sorted(Comparator.comparingLong(b -> Math.floorMod(Duration.between(s.getStart(), b.getStart()).toMinutes(), 1440)))
                    .map(b -> HM.format(b.getStart()) + "-" + HM.format(b.getEnd()))
                    .collect(java.util.stream.Collectors.joining("; "));
            csv.append(s.getDate()).append(',')
                    .append(s.getDate().getDayOfWeek().getDisplayName(java.time.format.TextStyle.SHORT, Locale.ENGLISH)).append(',')
                    .append(cell(s.getEmployee().getFullName())).append(',')
                    .append(cell(s.getTitle())).append(',')
                    .append(HM.format(s.getStart())).append(',')
                    .append(HM.format(s.getEnd())).append(',')
                    .append(cell(breaks)).append(',')
                    .append(String.format(Locale.ROOT, "%.2f", paid)).append('\n');
        }
        return csv.toString();
    }

    /** The person's shifts from 8 days before to 8 days after {@code date}: enough for both rest rules. */
    public List<ShiftDto> nearby(AppUserPrincipal currentUser, Long employeeId, LocalDate date) {
        requireManager(currentUser);
        Long org = currentUser.organizationId();
        AppUser employee = userRepository.findByIdAndOrganizationId(employeeId, org)
                .orElseThrow(() -> new IllegalArgumentException("Choose someone in your organisation"));
        return shiftRepository.findByOrganizationIdAndEmployeeIdAndDateBetween(org, employee.getId(), date.minusDays(8), date.plusDays(8))
                .stream().map(ScheduleService::toDto).toList();
    }

    /**
     * Rest rules for a shift at minutes [s, e) from midnight on {@code date}: 11 hours to any shift on another day,
     * and at least one unbroken 35-hour rest in each calendar week (Monday–Sunday) the shift touches.
     */
    private void checkRest(Long org, AppUser employee, Long shiftId, LocalDate date, long s, long e) {
        String who = employee.getFullName();
        LocalDate firstWeek = mondayOf(date), lastWeek = mondayOf(date.plusDays(e > 1440 ? 1 : 0));
        List<Shift> others = shiftRepository.findByOrganizationIdAndEmployeeIdAndDateBetween(
                org, employee.getId(), min(date.minusDays(2), firstWeek.minusDays(1)), max(date.plusDays(2), lastWeek.plusDays(6)));
        others.removeIf(o -> o.getId().equals(shiftId));

        for (Shift o : others) {
            if (o.getDate().equals(date)) continue;  // shifts on the same day may sit closer together
            long[] r = span(o.getDate(), o.getStart(), o.getEnd(), date);
            long gap = r[1] <= s ? s - r[1] : r[0] - e;
            if (gap >= 0 && gap < MIN_DAILY_REST) {
                throw new IllegalArgumentException(who + " needs 11 hours' rest between shifts. " + o.getTitle() + " "
                        + o.getStart().format(HM) + "–" + o.getEnd().format(HM) + " on " + o.getDate()
                        + " leaves only " + hours(gap) + ".");
            }
        }

        for (LocalDate monday = firstWeek; !monday.isAfter(lastWeek); monday = monday.plusWeeks(1)) {
            // Work in the week as minutes from Monday 00:00, clipped to the week; the longest gap is the weekly rest.
            List<long[]> work = new ArrayList<>();
            long off = ChronoUnit.DAYS.between(monday, date) * 1440;
            work.add(new long[]{s + off, e + off});
            for (Shift o : others) work.add(span(o.getDate(), o.getStart(), o.getEnd(), monday));
            work.sort((a, b) -> Long.compare(a[0], b[0]));
            long week = 7 * 1440, free = 0, longest = 0;
            for (long[] w : work) {
                long ws = Math.max(0, w[0]), we = Math.min(week, w[1]);
                if (we <= ws) continue;
                longest = Math.max(longest, ws - free);
                free = Math.max(free, we);
            }
            longest = Math.max(longest, week - free);
            if (longest < MIN_WEEKLY_REST) {
                throw new IllegalArgumentException(who + " needs 35 hours' rest in a row each week. With this shift, the longest rest in week "
                        + monday.get(java.time.temporal.IsoFields.WEEK_OF_WEEK_BASED_YEAR) + " is " + hours(longest) + ".");
            }
        }
    }

    /** "9 h" or "9 h 30 min". */
    private static String hours(long minutes) {
        return minutes / 60 + " h" + (minutes % 60 == 0 ? "" : " " + minutes % 60 + " min");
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
