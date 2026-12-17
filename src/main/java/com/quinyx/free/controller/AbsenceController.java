package com.quinyx.free.controller;

import com.quinyx.free.model.Absence;
import com.quinyx.free.model.AbsenceType;
import com.quinyx.free.model.Role;
import com.quinyx.free.security.AppUserPrincipal;
import com.quinyx.free.service.AbsenceService;
import com.quinyx.free.service.UserService;
import com.quinyx.free.web.AbsenceForm;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/** Employees request absences here; managers and admins add them and handle requests. */
@Controller
@RequestMapping("/absences")
@RequiredArgsConstructor
public class AbsenceController {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH);

    private final AbsenceService absenceService;
    private final UserService userService;

    @ModelAttribute
    void common(@AuthenticationPrincipal AppUserPrincipal currentUser, Model model) {
        model.addAttribute("currentUser", currentUser);
        model.addAttribute("types", AbsenceType.values());
    }

    @GetMapping
    public String page(@AuthenticationPrincipal AppUserPrincipal currentUser, Model model) {
        if (!model.containsAttribute("form")) {
            AbsenceForm form = new AbsenceForm();
            form.setStartDate(LocalDate.now());
            form.setEndDate(LocalDate.now());
            model.addAttribute("form", form);
        }
        return render(currentUser, model);
    }

    /** An employee's own request. Managers use {@link #add} instead. */
    @PostMapping("/request")
    public String request(@AuthenticationPrincipal AppUserPrincipal currentUser,
                          @Valid @ModelAttribute("form") AbsenceForm form, BindingResult result,
                          Model model, RedirectAttributes redirect) {
        if (result.hasErrors()) {
            return render(currentUser, model);
        }
        Absence a = absenceService.request(currentUser, form);
        redirect.addFlashAttribute("message", a.getType().getLabel() + " requested for " + range(a)
                + ". Your manager will approve or reject it.");
        return "redirect:/absences";
    }

    @PostMapping
    public String add(@AuthenticationPrincipal AppUserPrincipal currentUser,
                      @Valid @ModelAttribute("form") AbsenceForm form, BindingResult result,
                      Model model, RedirectAttributes redirect) {
        if (form.getEmployeeId() == null) {
            result.rejectValue("employeeId", "employee.required", "Choose who is absent");
        }
        if (result.hasErrors()) {
            return render(currentUser, model);
        }
        Absence a = absenceService.add(currentUser, form);
        redirect.addFlashAttribute("message", a.getType().getLabel() + " added for "
                + a.getEmployee().getFullName() + ", " + range(a) + ".");
        return "redirect:/absences";
    }

    @PostMapping("/{id}/approve")
    public String approve(@AuthenticationPrincipal AppUserPrincipal currentUser, @PathVariable Long id,
                          RedirectAttributes redirect) {
        Absence a = absenceService.decide(currentUser, id, true);
        redirect.addFlashAttribute("message", "Approved: " + a.getEmployee().getFullName() + ", "
                + a.getType().getLabel().toLowerCase(Locale.ROOT) + " " + range(a) + ".");
        return "redirect:/absences";
    }

    @PostMapping("/{id}/reject")
    public String reject(@AuthenticationPrincipal AppUserPrincipal currentUser, @PathVariable Long id,
                         RedirectAttributes redirect) {
        Absence a = absenceService.decide(currentUser, id, false);
        redirect.addFlashAttribute("message", "Rejected: " + a.getEmployee().getFullName() + ", "
                + a.getType().getLabel().toLowerCase(Locale.ROOT) + " " + range(a) + ".");
        return "redirect:/absences";
    }

    @PostMapping("/{id}/withdraw")
    public String withdraw(@AuthenticationPrincipal AppUserPrincipal currentUser, @PathVariable Long id,
                           RedirectAttributes redirect) {
        absenceService.withdraw(currentUser, id);
        redirect.addFlashAttribute("message", "Request withdrawn.");
        return "redirect:/absences";
    }

    private String render(AppUserPrincipal currentUser, Model model) {
        if (currentUser.role() == Role.USER) {
            model.addAttribute("absences", absenceService.mine(currentUser));
            return "absences/mine";
        }
        List<Absence> all = absenceService.all(currentUser);
        model.addAttribute("pending", all.stream().filter(Absence::isPending).toList());
        model.addAttribute("handled", all.stream().filter(a -> !a.isPending()).toList());
        model.addAttribute("employees", userService.listUsers(currentUser));
        return "absences/manage";
    }

    private static String range(Absence a) {
        return a.getStartDate().equals(a.getEndDate())
                ? DAY.format(a.getStartDate())
                : DAY.format(a.getStartDate()) + " – " + DAY.format(a.getEndDate());
    }
}
