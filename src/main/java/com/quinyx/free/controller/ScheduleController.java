package com.quinyx.free.controller;

import com.quinyx.free.model.Role;
import com.quinyx.free.security.AppUserPrincipal;
import com.quinyx.free.service.ScheduleService;
import com.quinyx.free.web.ScheduleDtos.*;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Map;

@Controller
@RequiredArgsConstructor
public class ScheduleController {

    private final ScheduleService scheduleService;

    /** The schedule page. {@code view} is day, week (default) or month; {@code date} is any day in the period. */
    @GetMapping("/schedule")
    public String page(@AuthenticationPrincipal AppUserPrincipal currentUser,
                       @RequestParam(required = false) String view,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                       // Older links use ?week=<a day in the week>.
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate week,
                       Model model) {
        String v = "day".equals(view) || "month".equals(view) ? view : "week";
        LocalDate anchor = date != null ? date : week != null ? week : LocalDate.now();
        LocalDate from, to, prev, next;
        switch (v) {
            case "day" -> { from = anchor; to = anchor; prev = anchor.minusDays(1); next = anchor.plusDays(1); }
            case "month" -> {
                LocalDate first = anchor.withDayOfMonth(1);
                from = ScheduleService.mondayOf(first);
                to = ScheduleService.mondayOf(first.plusMonths(1).minusDays(1)).plusDays(6);
                prev = anchor.minusMonths(1);
                next = anchor.plusMonths(1);
            }
            default -> {
                from = ScheduleService.mondayOf(anchor);
                to = from.plusDays(6);
                prev = anchor.minusWeeks(1);
                next = anchor.plusWeeks(1);
            }
        }
        model.addAttribute("currentUser", currentUser);
        model.addAttribute("view", v);
        model.addAttribute("date", anchor);
        model.addAttribute("from", from);
        model.addAttribute("to", to);
        model.addAttribute("prevDate", prev);
        model.addAttribute("nextDate", next);
        return "schedule";
    }

    @GetMapping(value = "/schedule/export.csv")
    public ResponseEntity<byte[]> export(@AuthenticationPrincipal AppUserPrincipal currentUser,
                                         @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                         @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        if (currentUser.role() == Role.USER) throw new AccessDeniedException("Only managers and admins can export");
        if (to.isBefore(from)) throw new IllegalArgumentException("The last day can't be before the first day");
        String csv = scheduleService.exportCsv(currentUser, from, to);
        // A byte-order mark so Excel reads å, ä and ö correctly.
        byte[] body = ("﻿" + csv).getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"schedule_" + from + "_" + to + ".csv\"")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(body);
    }

    @GetMapping("/api/schedule")
    @ResponseBody
    public ScheduleDto schedule(@AuthenticationPrincipal AppUserPrincipal currentUser,
                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate week) {
        if (from == null || to == null) {
            if (week == null) throw new IllegalArgumentException("Give from and to");
            from = ScheduleService.mondayOf(week);
            to = from.plusDays(6);
        }
        return scheduleService.range(currentUser, from, to);
    }

    /** The person's shifts a week either side of a date, so the shift dialog can show rest between shifts. */
    @GetMapping("/api/shifts/nearby")
    @ResponseBody
    public java.util.List<com.quinyx.free.web.ScheduleDtos.ShiftDto> nearby(@AuthenticationPrincipal AppUserPrincipal currentUser,
                                         @RequestParam Long employeeId,
                                         @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return scheduleService.nearby(currentUser, employeeId, date);
    }

    @PostMapping("/api/shifts")
    @ResponseBody
    public SaveShiftResponse save(@AuthenticationPrincipal AppUserPrincipal currentUser, @RequestBody SaveShiftRequest req) {
        return scheduleService.save(currentUser, req);
    }

    @PostMapping("/api/absences/part-day")
    @ResponseBody
    public SaveAbsenceResponse addAbsence(@AuthenticationPrincipal AppUserPrincipal currentUser, @RequestBody SaveAbsenceRequest req) {
        return scheduleService.addAbsence(currentUser, req);
    }

    @PutMapping("/api/absences/part-day/{id}")
    @ResponseBody
    public SaveAbsenceResponse updateAbsence(@AuthenticationPrincipal AppUserPrincipal currentUser, @PathVariable Long id,
                                             @RequestBody SaveAbsenceRequest req) {
        return scheduleService.updateAbsence(currentUser, id, req);
    }

    @DeleteMapping("/api/absences/part-day/{id}")
    @ResponseBody
    public Map<String, Object> deleteAbsence(@AuthenticationPrincipal AppUserPrincipal currentUser, @PathVariable Long id) {
        int restored = scheduleService.deleteAbsence(currentUser, id);
        return Map.of("deleted", id, "shiftsRestored", restored);
    }

    @PutMapping("/api/templates/{id}")
    @ResponseBody
    public TemplateDto updateTemplate(@AuthenticationPrincipal AppUserPrincipal currentUser, @PathVariable Long id,
                                      @RequestBody UpdateTemplateRequest req) {
        return scheduleService.updateTemplate(currentUser, id, req);
    }

    @PostMapping("/api/schedule/copy")
    @ResponseBody
    public CopyWeekResult copyWeek(@AuthenticationPrincipal AppUserPrincipal currentUser, @RequestBody CopyWeekRequest req) {
        return scheduleService.copyWeek(currentUser, req);
    }

    @DeleteMapping("/api/shifts/{id}")
    @ResponseBody
    public Map<String, Object> delete(@AuthenticationPrincipal AppUserPrincipal currentUser, @PathVariable Long id) {
        scheduleService.delete(currentUser, id);
        return Map.of("deleted", id);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseBody
    public ResponseEntity<Map<String, String>> badRequest(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler(AccessDeniedException.class)
    @ResponseBody
    public ResponseEntity<Map<String, String>> forbidden(AccessDeniedException e) {
        return ResponseEntity.status(403).body(Map.of("error", e.getMessage()));
    }
}
