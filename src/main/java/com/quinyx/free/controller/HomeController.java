package com.quinyx.free.controller;

import com.quinyx.free.security.AppUserPrincipal;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class HomeController {

    @GetMapping("/")
    public String home(@AuthenticationPrincipal AppUserPrincipal currentUser) {
        return currentUser != null ? "redirect:/dashboard" : "index";
    }

    @GetMapping("/dashboard")
    public String dashboard(@AuthenticationPrincipal AppUserPrincipal currentUser, Model model) {
        model.addAttribute("currentUser", currentUser);
        return "dashboard";
    }
}
