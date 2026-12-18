package com.quizora.backend.account;

import static com.quizora.backend.account.SecurityConfig.user;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class AccountController {
    record Session(String token, Accounts.Profile profile) {}

    private final Accounts accounts;
    private final JwtEncoder encoder;

    public AccountController(Accounts accounts, JwtEncoder encoder) {
        this.accounts = accounts;
        this.encoder = encoder;
    }

    @PostMapping("/auth/register")
    @ResponseStatus(HttpStatus.CREATED)
    Session register(@Valid @RequestBody Accounts.Registration input) {
        return session(accounts.register(input));
    }

    @PostMapping("/auth/login")
    Session login(@Valid @RequestBody Accounts.Login input) {
        return session(accounts.login(input));
    }

    @GetMapping("/profile")
    Accounts.Profile profile(@AuthenticationPrincipal Jwt jwt) {
        return accounts.get(user(jwt));
    }

    @PutMapping("/profile")
    Accounts.Profile update(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Accounts.Update input) {
        return accounts.update(user(jwt), input);
    }

    private Session session(Accounts.Profile profile) {
        return new Session(SecurityConfig.issue(encoder, profile), profile);
    }
}
