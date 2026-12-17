package com.quinyx.free.controller;

import com.quinyx.free.security.AppUserPrincipal;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class HomeController {

    @GetMapping("/")
    public String home(@AuthenticationPrincipal AppUserPrincipal currentUser) {
        return currentUser != null ? "redirect:/schedule" : "index";
    }

    /** The schedule is the app's home page; old links to the dashboard land there. */
    @GetMapping("/dashboard")
    public String dashboard() {
        return "redirect:/schedule";
    }
}
