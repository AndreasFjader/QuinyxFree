package com.quinyx.free.controller;

import com.quinyx.free.catalog.SignupCatalog;
import com.quinyx.free.model.AppUser;
import com.quinyx.free.security.AppUserPrincipal;
import com.quinyx.free.service.EmailAlreadyUsedException;
import com.quinyx.free.service.UserService;
import com.quinyx.free.web.SignupForm;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.stereotype.Controller;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;

@Controller
@RequiredArgsConstructor
public class AuthController {

    private final UserService userService;
    private final SignupCatalog catalog;
    private final SecurityContextRepository securityContextRepository;
    private final SecurityContextHolderStrategy contextHolder = SecurityContextHolder.getContextHolderStrategy();

    @GetMapping("/login")
    public String login() {
        return "login";
    }

    @ModelAttribute("catalog")
    public SignupCatalog catalog() {
        return catalog;
    }

    @GetMapping("/signup")
    public String signupForm(@ModelAttribute("form") SignupForm form) {
        return "signup";
    }

    @PostMapping("/signup")
    public String signup(@Valid @ModelAttribute("form") SignupForm form, BindingResult result,
                         HttpServletRequest request, HttpServletResponse response) {
        checkChoices(form, result);
        if (result.hasErrors()) {
            return "signup";
        }
        AppUser manager;
        try {
            manager = userService.signUp(form);
        } catch (EmailAlreadyUsedException e) {
            result.rejectValue("email", "email.taken", e.getMessage());
            return "signup";
        }
        logIn(manager, request, response);
        return "redirect:/dashboard?welcome";
    }

    /** Rejects codes that aren't in the catalogue, and an agreement that doesn't belong to the chosen market. */
    private void checkChoices(SignupForm form, BindingResult result) {
        if (form.getMarket() != null && !form.getMarket().isBlank() && !catalog.isKnownMarket(form.getMarket())) {
            result.rejectValue("market", "market.unknown", "Choose a market from the list");
        }
        if (form.getIndustry() != null && !form.getIndustry().isBlank() && !catalog.isKnownIndustry(form.getIndustry())) {
            result.rejectValue("industry", "industry.unknown", "Choose an industry from the list");
        }
        if (form.getCollectiveAgreement() != null && !form.getCollectiveAgreement().isBlank()
                && !catalog.isAgreementValidFor(form.getMarket(), form.getCollectiveAgreement())) {
            result.rejectValue("collectiveAgreement", "agreement.market", "That agreement doesn't apply in the chosen market");
        }
    }

    /** Signs the new manager straight in, so they don't have to log in after signing up. */
    private void logIn(AppUser user, HttpServletRequest request, HttpServletResponse response) {
        AppUserPrincipal principal = AppUserPrincipal.from(user);
        var authentication = UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities());
        if (request.getSession(false) != null) {
            request.changeSessionId();
        }
        SecurityContext context = contextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        contextHolder.setContext(context);
        securityContextRepository.saveContext(context, request, response);
    }
}
