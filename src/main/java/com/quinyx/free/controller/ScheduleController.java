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

    @GetMapping("/schedule")
    public String page(@AuthenticationPrincipal AppUserPrincipal currentUser,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate week,
                       Model model) {
        model.addAttribute("currentUser", currentUser);
        model.addAttribute("weekStart", ScheduleService.mondayOf(week == null ? LocalDate.now() : week));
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
    public WeekDto week(@AuthenticationPrincipal AppUserPrincipal currentUser,
                        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate week) {
        return scheduleService.week(currentUser, week);
    }

    @PostMapping("/api/shifts")
    @ResponseBody
    public SaveShiftResponse save(@AuthenticationPrincipal AppUserPrincipal currentUser, @RequestBody SaveShiftRequest req) {
        return scheduleService.save(currentUser, req);
    }

    @PutMapping("/api/templates/{id}")
    @ResponseBody
    public TemplateDto updateTemplate(@AuthenticationPrincipal AppUserPrincipal currentUser, @PathVariable Long id,
                                      @RequestBody UpdateTemplateRequest req) {
        return scheduleService.updateTemplate(currentUser, id, req);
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
