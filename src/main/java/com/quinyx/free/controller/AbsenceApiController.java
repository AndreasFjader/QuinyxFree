package com.quinyx.free.controller;

import com.quinyx.free.model.Absence;
import com.quinyx.free.model.Role;
import com.quinyx.free.security.AppUserPrincipal;
import com.quinyx.free.service.AbsenceService;
import com.quinyx.free.web.AbsenceForm;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.ObjectError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;

import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;

/**
 * Absences from the schedule page. A manager's absence is approved straight away; an employee's is a request
 * that waits for a manager, who approves or declines it from the bell on that person's row.
 */
@RestController
@RequestMapping("/api/absences")
@RequiredArgsConstructor
public class AbsenceApiController {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH);

    private final AbsenceService absenceService;

    @PostMapping
    public Map<String, Object> add(@AuthenticationPrincipal AppUserPrincipal currentUser, @Valid @RequestBody AbsenceForm form) {
        if (currentUser.role() == Role.USER) {
            if (form.getEmployeeId() != null && !form.getEmployeeId().equals(currentUser.userId())) {
                throw new AccessDeniedException("You can only ask for time off for yourself");
            }
            Absence a = absenceService.request(currentUser, form);
            return result(a, a.getType().getLabel() + " requested for " + range(a) + ". Your manager will approve or decline it.");
        }
        Absence a = absenceService.add(currentUser, form);
        return result(a, a.getType().getLabel() + " added for " + a.getEmployee().getFullName() + ", " + range(a));
    }

    @PostMapping("/{id}/approve")
    public Map<String, Object> approve(@AuthenticationPrincipal AppUserPrincipal currentUser, @PathVariable Long id) {
        Absence a = absenceService.decide(currentUser, id, true);
        return result(a, "Approved: " + a.getEmployee().getFullName() + ", " + a.getType().getLabel().toLowerCase(Locale.ROOT) + " " + range(a));
    }

    @PostMapping("/{id}/decline")
    public Map<String, Object> decline(@AuthenticationPrincipal AppUserPrincipal currentUser, @PathVariable Long id) {
        Absence a = absenceService.decide(currentUser, id, false);
        return result(a, "Declined: " + a.getEmployee().getFullName() + ", " + a.getType().getLabel().toLowerCase(Locale.ROOT) + " " + range(a));
    }

    /** An employee takes back their own request while it is still waiting. */
    @DeleteMapping("/{id}")
    public Map<String, Object> withdraw(@AuthenticationPrincipal AppUserPrincipal currentUser, @PathVariable Long id) {
        absenceService.withdraw(currentUser, id);
        return Map.of("id", id, "message", "Request withdrawn");
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, String>> invalid(MethodArgumentNotValidException e) {
        String message = e.getBindingResult().getAllErrors().stream().findFirst()
                .map(ObjectError::getDefaultMessage).orElse("Check the absence and try again");
        return ResponseEntity.badRequest().body(Map.of("error", message));
    }

    @ExceptionHandler({IllegalArgumentException.class, IllegalStateException.class})
    public ResponseEntity<Map<String, String>> badRequest(RuntimeException e) {
        return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Map<String, String>> forbidden(AccessDeniedException e) {
        return ResponseEntity.status(403).body(Map.of("error", e.getMessage()));
    }

    private static Map<String, Object> result(Absence a, String message) {
        return Map.of("id", a.getId(), "startDate", a.getStartDate().toString(), "message", message);
    }

    private static String range(Absence a) {
        return a.getStartDate().equals(a.getEndDate())
                ? DAY.format(a.getStartDate())
                : DAY.format(a.getStartDate()) + " – " + DAY.format(a.getEndDate());
    }
}
