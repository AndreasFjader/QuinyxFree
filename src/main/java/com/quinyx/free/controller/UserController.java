package com.quinyx.free.controller;

import com.quinyx.free.security.AppUserPrincipal;
import com.quinyx.free.service.AbsenceService;
import com.quinyx.free.service.EmailAlreadyUsedException;
import com.quinyx.free.service.UserService;
import com.quinyx.free.web.NewUserForm;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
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
