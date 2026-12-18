package com.quinyx.free.service;

import com.quinyx.free.catalog.SignupCatalog;
import com.quinyx.free.model.AppUser;
import com.quinyx.free.model.Organization;
import com.quinyx.free.model.Role;
import com.quinyx.free.repository.AbsenceRepository;
import com.quinyx.free.repository.AppUserRepository;
import com.quinyx.free.repository.OrganizationRepository;
import com.quinyx.free.repository.ShiftRepository;
import com.quinyx.free.security.AppUserPrincipal;
import com.quinyx.free.web.EditUserForm;
import com.quinyx.free.web.NewUserForm;
import com.quinyx.free.web.SignupForm;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

@Service
@RequiredArgsConstructor
public class UserService {

    /** Roles a manager or admin may give to users they add. */
    public static final List<Role> ASSIGNABLE_ROLES = List.of(Role.ADMIN, Role.USER);

    private final AppUserRepository userRepository;
    private final OrganizationRepository organizationRepository;
    private final AbsenceRepository absenceRepository;
    private final ShiftRepository shiftRepository;
    private final PasswordEncoder passwordEncoder;

    /** Creates a new organization with the signing-up person as its manager. */
    @Transactional
    public AppUser signUp(SignupForm form) {
        String email = normalizeEmail(form.getEmail());
        ensureEmailFree(email);

        Organization organization = new Organization(form.getOrganizationName().trim());
        organization.setMarketCode(form.getMarket());
        if (SignupCatalog.OTHER_MARKET.equals(form.getMarket())) {
            organization.setMarketOther(form.getMarketOther().trim());
        }
        organization.setIndustry(form.getIndustry());
        organization.setCollectiveAgreement(form.getCollectiveAgreement());
        organization = organizationRepository.save(organization);
        return userRepository.save(newUser(form.getFirstName(), form.getLastName(), email, form.getPassword(),
                Role.MANAGER, organization, null, null));
    }

    /** Adds an Admin or User to the current user's organization. */
    @Transactional
    public AppUser addUser(AppUserPrincipal currentUser, NewUserForm form) {
        if (!ASSIGNABLE_ROLES.contains(form.getRole())) {
            throw new AccessDeniedException("Role " + form.getRole() + " cannot be assigned");
        }
        String email = normalizeEmail(form.getEmail());
        ensureEmailFree(email);

        Organization organization = organizationRepository.getReferenceById(currentUser.organizationId());
        return userRepository.save(newUser(form.getFirstName(), form.getLastName(), email, form.getPassword(),
                form.getRole(), organization, form.getBadgeNumber(), form.getDateOfBirth()));
    }

    @Transactional(readOnly = true)
    public List<AppUser> listUsers(AppUserPrincipal currentUser) {
        return userRepository.findByOrganizationId(currentUser.organizationId()).stream()
                .sorted(Comparator.comparing(AppUser::getRole)
                        .thenComparing(AppUser::getLastName, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(AppUser::getFirstName, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    /**
     * Finds a user in the current user's organization that the current user may edit.
     * Only the manager may edit the manager's account.
     */
    @Transactional(readOnly = true)
    public AppUser getEditableUser(AppUserPrincipal currentUser, Long userId) {
        AppUser user = userRepository.findByIdAndOrganizationId(userId, currentUser.organizationId())
                .orElseThrow(() -> new AccessDeniedException("User not found in your organization"));
        if (user.getRole() == Role.MANAGER && !user.getId().equals(currentUser.userId())) {
            throw new AccessDeniedException("Only the manager can edit the manager's account");
        }
        return user;
    }

    /** Whether the role of this user can be changed by the current user. */
    public static boolean canChangeRole(AppUserPrincipal currentUser, AppUser user) {
        return user.getRole() != Role.MANAGER && !user.getId().equals(currentUser.userId());
    }

    /**
     * Updates an employee's details. The manager always stays manager, and nobody can change their own role.
     */
    @Transactional
    public AppUser updateUser(AppUserPrincipal currentUser, Long userId, EditUserForm form) {
        AppUser user = getEditableUser(currentUser, userId);

        if (canChangeRole(currentUser, user) && form.getRole() != null && form.getRole() != user.getRole()) {
            if (!ASSIGNABLE_ROLES.contains(form.getRole())) {
                throw new AccessDeniedException("Role " + form.getRole() + " cannot be assigned");
            }
            user.setRole(form.getRole());
        }

        String email = normalizeEmail(form.getEmail());
        if (!email.equalsIgnoreCase(user.getEmail())) {
            ensureEmailFree(email);
            user.setEmail(email);
        }
        user.setFirstName(form.getFirstName().trim());
        user.setLastName(form.getLastName().trim());
        if (form.getBadgeNumber() != null && !form.getBadgeNumber().isBlank()) {
            user.setBadgeNumber(form.getBadgeNumber().trim());
        } else if (user.getBadgeNumber() == null) {
            user.setBadgeNumber(nextBadgeNumber());
        }
        user.setDateOfBirth(form.getDateOfBirth());
        if (form.getNewPassword() != null && !form.getNewPassword().isEmpty()) {
            user.setPasswordHash(passwordEncoder.encode(form.getNewPassword()));
        }
        return user;
    }

    /** Removes a user from the current user's organization. Managers and yourself cannot be removed. */
    @Transactional
    public void deleteUser(AppUserPrincipal currentUser, Long userId) {
        AppUser user = userRepository.findByIdAndOrganizationId(userId, currentUser.organizationId())
                .orElseThrow(() -> new AccessDeniedException("User not found in your organization"));
        if (user.getId().equals(currentUser.userId())) {
            throw new AccessDeniedException("You cannot remove yourself");
        }
        if (user.getRole() == Role.MANAGER) {
            throw new AccessDeniedException("The manager cannot be removed");
        }
        absenceRepository.deleteAll(absenceRepository.findByEmployeeId(user.getId()));
        shiftRepository.deleteAll(shiftRepository.findByEmployeeId(user.getId()));
        userRepository.delete(user);
    }

    private AppUser newUser(String firstName, String lastName, String email, String rawPassword,
                            Role role, Organization organization, String badgeNumber, LocalDate dateOfBirth) {
        AppUser user = new AppUser();
        user.setFirstName(firstName.trim());
        user.setLastName(lastName.trim());
        user.setEmail(email);
        user.setPasswordHash(passwordEncoder.encode(rawPassword));
        user.setRole(role);
        user.setOrganization(organization);
        user.setBadgeNumber(badgeNumber == null || badgeNumber.isBlank()
                ? nextBadgeNumber()
                : badgeNumber.trim());
        user.setDateOfBirth(dateOfBirth);
        return user;
    }

    /** Badge numbers count up from 1 across all users. */
    private String nextBadgeNumber() {
        return String.valueOf(userRepository.findHighestNumericBadgeNumber() + 1);
    }

    private void ensureEmailFree(String email) {
        if (userRepository.existsByEmailIgnoreCase(email)) {
            throw new EmailAlreadyUsedException(email);
        }
    }

    private static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
