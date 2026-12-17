package com.quinyx.free.controller;

import com.quinyx.free.model.Role;
import com.quinyx.free.security.AppUserPrincipal;
import com.quinyx.free.service.AbsenceService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/** Puts the number of absence requests waiting for review in every page, for the top bar. */
@ControllerAdvice
@RequiredArgsConstructor
public class NavModelAdvice {

    private final AbsenceService absenceService;

    @ModelAttribute("pendingAbsenceCount")
    long pendingAbsenceCount(@AuthenticationPrincipal AppUserPrincipal currentUser) {
        if (currentUser == null || currentUser.role() == Role.USER) {
            return 0;
        }
        return absenceService.pendingCount(currentUser);
    }
}
