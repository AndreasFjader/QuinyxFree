package com.quinyx.free.security;

import com.quinyx.free.model.AppUser;
import com.quinyx.free.model.Role;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.Collection;
import java.util.List;

/**
 * The logged-in user. Carries the organization id so every query can be scoped to the user's organization.
 */
public record AppUserPrincipal(
        Long userId,
        Long organizationId,
        String organizationName,
        String email,
        String fullName,
        Role role,
        String passwordHash
) implements UserDetails {

    public static AppUserPrincipal from(AppUser user) {
        return new AppUserPrincipal(
                user.getId(),
                user.getOrganization().getId(),
                user.getOrganization().getName(),
                user.getEmail(),
                user.getFullName(),
                user.getRole(),
                user.getPasswordHash());
    }

    /** "Linnea Berg" → "LB", for the avatar in the top bar. */
    public String initials() {
        StringBuilder sb = new StringBuilder();
        for (String part : fullName.trim().split("\\s+")) {
            if (!part.isEmpty() && sb.length() < 2) {
                sb.append(Character.toUpperCase(part.charAt(0)));
            }
        }
        return sb.toString();
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority("ROLE_" + role.name()));
    }

    @Override
    public String getPassword() {
        return passwordHash;
    }

    @Override
    public String getUsername() {
        return email;
    }
}
