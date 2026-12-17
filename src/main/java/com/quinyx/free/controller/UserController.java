package com.quinyx.free.controller;

import com.quinyx.free.security.AppUserPrincipal;
import com.quinyx.free.service.AbsenceService;
import com.quinyx.free.service.EmailAlreadyUsedException;
import com.quinyx.free.service.UserService;
import com.quinyx.free.model.AppUser;
import com.quinyx.free.web.EditUserForm;
import com.quinyx.free.web.NewUserForm;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/users")
@RequiredArgsConstructor
public class UserController {

  private final UserService userService;
  private final AbsenceService absenceService;
  private final SecurityContextRepository securityContextRepository;

  @ModelAttribute
  void common(@AuthenticationPrincipal AppUserPrincipal currentUser, Model model) {
    model.addAttribute("currentUser", currentUser);
    model.addAttribute("roles", UserService.ASSIGNABLE_ROLES);
  }

  @GetMapping
  public String list(@AuthenticationPrincipal AppUserPrincipal currentUser, Model model) {
    model.addAttribute("users", userService.listUsers(currentUser));
    model.addAttribute("pendingByEmployee", absenceService.pendingByEmployee(currentUser));
    return "users/list";
  }

  @GetMapping("/new")
  public String newUserForm(@ModelAttribute("form") NewUserForm form) {
    return "users/form";
  }

  @PostMapping
  public String create(
      @AuthenticationPrincipal AppUserPrincipal currentUser,
      @Valid @ModelAttribute("form") NewUserForm form,
      BindingResult result,
      RedirectAttributes redirect) {
    if (result.hasErrors()) {
      return "users/form";
    }
    try {
      var user = userService.addUser(currentUser, form);
      redirect.addFlashAttribute(
          "message", user.getFullName() + " was added as " + user.getRole().getLabel() + ".");
    } catch (EmailAlreadyUsedException e) {
      result.rejectValue("email", "email.taken", e.getMessage());
      return "users/form";
    }
    return "redirect:/users";
  }

  @GetMapping("/{id}/edit")
  public String editForm(
      @AuthenticationPrincipal AppUserPrincipal currentUser, @PathVariable Long id, Model model) {
    AppUser employee = userService.getEditableUser(currentUser, id);
    model.addAttribute("form", EditUserForm.from(employee));
    addEditModel(currentUser, employee, model);
    return "users/edit";
  }

  @PostMapping("/{id}")
  public String update(
      @AuthenticationPrincipal AppUserPrincipal currentUser,
      @PathVariable Long id,
      @Valid @ModelAttribute("form") EditUserForm form,
      BindingResult result,
      Model model,
      RedirectAttributes redirect,
      HttpServletRequest request,
      HttpServletResponse response) {
    AppUser employee = userService.getEditableUser(currentUser, id);
    if (result.hasErrors()) {
      addEditModel(currentUser, employee, model);
      return "users/edit";
    }
    AppUser updated;
    try {
      updated = userService.updateUser(currentUser, id, form);
    } catch (EmailAlreadyUsedException e) {
      result.rejectValue("email", "email.taken", e.getMessage());
      addEditModel(currentUser, employee, model);
      return "users/edit";
    }
    if (updated.getId().equals(currentUser.userId())) {
      refreshLogin(currentUser, updated, request, response);
    }
    redirect.addFlashAttribute("message", updated.getFullName() + " was updated.");
    return "redirect:/users";
  }

  private void addEditModel(AppUserPrincipal currentUser, AppUser employee, Model model) {
    model.addAttribute("employee", employee);
    model.addAttribute("canChangeRole", UserService.canChangeRole(currentUser, employee));
  }

  /** Keeps the signed-in session in step after you edit your own name or email. */
  private void refreshLogin(
      AppUserPrincipal currentUser, AppUser user, HttpServletRequest request, HttpServletResponse response) {
    // The organization can't change here, so reuse it rather than load it outside the transaction.
    AppUserPrincipal principal = new AppUserPrincipal(
        user.getId(), currentUser.organizationId(), currentUser.organizationName(),
        user.getEmail(), user.getFullName(), user.getRole(), user.getPasswordHash());
    SecurityContext context = SecurityContextHolder.createEmptyContext();
    context.setAuthentication(
        UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()));
    SecurityContextHolder.setContext(context);
    securityContextRepository.saveContext(context, request, response);
  }

  @PostMapping("/{id}/delete")
  public String delete(
      @AuthenticationPrincipal AppUserPrincipal currentUser,
      @PathVariable Long id,
      RedirectAttributes redirect) {
    userService.deleteUser(currentUser, id);
    redirect.addFlashAttribute("message", "User removed.");
    return "redirect:/users";
  }
}
