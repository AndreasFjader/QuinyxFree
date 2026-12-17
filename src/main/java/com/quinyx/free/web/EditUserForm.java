package com.quinyx.free.web;

import com.quinyx.free.model.AppUser;
import com.quinyx.free.model.Role;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;

@Data
public class EditUserForm {

    @NotBlank(message = "First name is required")
    @Size(max = 80)
    private String firstName;

    @NotBlank(message = "Last name is required")
    @Size(max = 80)
    private String lastName;

    @NotBlank(message = "Email is required")
    @Email(message = "Enter a valid email address")
    @Size(max = 190)
    private String email;

    /** Optional: left blank, the employee keeps their badge, or gets the next free number if they had none. */
    @Size(max = 255)
    private String badgeNumber;

    @NotNull(message = "Date of birth is required")
    @Past(message = "Date of birth must be in the past")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate dateOfBirth;

    /** Ignored for the manager and for your own account, whose role can't change. */
    private Role role;

    /** Optional: left blank, the password stays as it is. */
    private String newPassword;

    @AssertTrue(message = "Password must be 6–72 characters")
    public boolean isNewPasswordValid() {
        return newPassword == null || newPassword.isEmpty()
                || (newPassword.length() >= 6 && newPassword.length() <= 72);
    }

    public static EditUserForm from(AppUser user) {
        EditUserForm form = new EditUserForm();
        form.setFirstName(user.getFirstName());
        form.setLastName(user.getLastName());
        form.setEmail(user.getEmail());
        form.setBadgeNumber(user.getBadgeNumber());
        form.setDateOfBirth(user.getDateOfBirth());
        form.setRole(user.getRole());
        return form;
    }
}
