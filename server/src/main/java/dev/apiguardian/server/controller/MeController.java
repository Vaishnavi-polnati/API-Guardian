package dev.apiguardian.server.controller;

import dev.apiguardian.server.security.Caller;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/me")
public class MeController {

    public record Me(boolean admin, Long projectId) {
    }

    @GetMapping
    public Me me(@AuthenticationPrincipal Caller caller) {
        return new Me(caller.admin(), caller.projectId());
    }
}
