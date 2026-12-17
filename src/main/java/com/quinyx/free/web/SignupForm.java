package com.quinyx.free.web;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import com.quinyx.free.catalog.SignupCatalog;
import lombok.Data;

@Data
public class SignupForm {

    @NotBlank(message = "Organisation name is required")
    @Size(max = 120)
    private String organizationName;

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

    @NotBlank(message = "Password is required")
    @Size(min = 6, max = 72, message = "Password must be 6–72 characters")
    private String password;

    private String confirmPassword;

    @NotBlank(message = "Choose the market you're active in")
    private String market;

    @Size(max = 80)
    private String marketOther;

    @NotBlank(message = "Choose your industry")
    private String industry;

    @NotBlank(message = "Choose a collective agreement, or say none applies")
    private String collectiveAgreement;

    @AssertTrue(message = "Type the market you're active in")
    public boolean isMarketOtherFilled() {
        return !SignupCatalog.OTHER_MARKET.equals(market) || (marketOther != null && !marketOther.isBlank());
    }

    @AssertTrue(message = "Passwords do not match")
    public boolean isPasswordConfirmed() {
        return password != null && password.equals(confirmPassword);
    }
}
