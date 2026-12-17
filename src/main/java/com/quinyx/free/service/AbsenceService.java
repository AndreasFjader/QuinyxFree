package com.quinyx.free.service;

import com.quinyx.free.model.*;
import com.quinyx.free.repository.AbsenceRepository;
import com.quinyx.free.repository.AppUserRepository;
import com.quinyx.free.repository.OrganizationRepository;
import com.quinyx.free.security.AppUserPrincipal;
import com.quinyx.free.web.AbsenceForm;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class AbsenceService {

    private final AbsenceRepository absenceRepository;
    private final AppUserRepository userRepository;
    private final OrganizationRepository organizationRepository;

    /** An employee asks for an absence for themselves. It waits for a manager. */
    @Transactional
    public Absence request(AppUserPrincipal currentUser, AbsenceForm form) {
        AppUser me = userRepository.getReferenceById(currentUser.userId());
        Absence absence = newAbsence(currentUser, me, form);
        absence.setStatus(AbsenceStatus.PENDING);
        return absenceRepository.save(absence);
    }

    /** A manager or admin adds an absence for anyone in the organisation. No approval needed. */
    @Transactional
    public Absence add(AppUserPrincipal currentUser, AbsenceForm form) {
        requireManager(currentUser);
        if (form.getEmployeeId() == null) {
            throw new IllegalArgumentException("Choose who is absent");
        }
        AppUser employee = userRepository.findByIdAndOrganizationId(form.getEmployeeId(), currentUser.organizationId())
                .orElseThrow(() -> new AccessDeniedException("Employee not found in your organisation"));
        Absence absence = newAbsence(currentUser, employee, form);
        absence.setStatus(AbsenceStatus.APPROVED);
        absence.setDecidedByName(currentUser.fullName());
        absence.setDecidedAt(LocalDateTime.now());
        return absenceRepository.save(absence);
    }

    /** Approves or rejects a pending request. */
    @Transactional
    public Absence decide(AppUserPrincipal currentUser, Long absenceId, boolean approve) {
        requireManager(currentUser);
        Absence absence = absenceRepository.findByIdAndOrganizationId(absenceId, currentUser.organizationId())
                .orElseThrow(() -> new AccessDeniedException("Absence not found in your organisation"));
        if (!absence.isPending()) {
            throw new IllegalStateException("This request has already been handled");
        }
        absence.setStatus(approve ? AbsenceStatus.APPROVED : AbsenceStatus.REJECTED);
        absence.setDecidedByName(currentUser.fullName());
        absence.setDecidedAt(LocalDateTime.now());
        return absence;
    }

    /** An employee withdraws their own request while it is still pending. */
    @Transactional
    public void withdraw(AppUserPrincipal currentUser, Long absenceId) {
        Absence absence = absenceRepository.findByIdAndOrganizationId(absenceId, currentUser.organizationId())
                .filter(a -> a.getEmployee().getId().equals(currentUser.userId()))
                .orElseThrow(() -> new AccessDeniedException("Absence not found"));
        if (!absence.isPending()) {
            throw new IllegalStateException("Only requests waiting for approval can be withdrawn");
        }
        absenceRepository.delete(absence);
    }

    @Transactional(readOnly = true)
    public List<Absence> mine(AppUserPrincipal currentUser) {
        return absenceRepository.findByEmployeeIdOrderByStartDateDesc(currentUser.userId());
    }

    @Transactional(readOnly = true)
    public List<Absence> all(AppUserPrincipal currentUser) {
        requireManager(currentUser);
        return absenceRepository.findByOrganizationIdOrderByStartDateDesc(currentUser.organizationId());
    }

    @Transactional(readOnly = true)
    public long pendingCount(AppUserPrincipal currentUser) {
        return absenceRepository.countByOrganizationIdAndStatus(currentUser.organizationId(), AbsenceStatus.PENDING);
    }

    /** Employee id → number of requests waiting for a manager. */
    @Transactional(readOnly = true)
    public Map<Long, Long> pendingByEmployee(AppUserPrincipal currentUser) {
        Map<Long, Long> counts = new HashMap<>();
        for (Object[] row : absenceRepository.countPendingByEmployee(currentUser.organizationId())) {
            counts.put((Long) row[0], (Long) row[1]);
        }
        return counts;
    }

    private Absence newAbsence(AppUserPrincipal currentUser, AppUser employee, AbsenceForm form) {
        Absence absence = new Absence();
        absence.setOrganization(organizationRepository.getReferenceById(currentUser.organizationId()));
        absence.setEmployee(employee);
        absence.setType(form.getType());
        absence.setStartDate(form.getStartDate());
        absence.setEndDate(form.getEndDate());
        String comment = form.getComment() == null ? null : form.getComment().trim();
        absence.setComment(comment == null || comment.isEmpty() ? null : comment);
        absence.setRequestedByName(currentUser.fullName());
        return absence;
    }

    private static void requireManager(AppUserPrincipal currentUser) {
        if (currentUser.role() == Role.USER) {
            throw new AccessDeniedException("Only managers and admins can do this");
        }
    }
}
