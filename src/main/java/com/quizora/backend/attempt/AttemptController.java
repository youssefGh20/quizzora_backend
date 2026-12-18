package com.quizora.backend.attempt;

import static com.quizora.backend.account.SecurityConfig.*;
import java.util.List;
import java.util.UUID;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class AttemptController {
    private final Attempts attempts;

    public AttemptController(Attempts attempts) {
        this.attempts = attempts;
    }

    @PostMapping("/quizzes/{id}/attempts")
    Attempts.View start(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @Valid @RequestBody Attempts.Start input) {
        return attempts.start(user(jwt), id, input);
    }

    @GetMapping("/attempts")
    List<Attempts.Summary> history(@AuthenticationPrincipal Jwt jwt) {
        return attempts.history(user(jwt));
    }

    @GetMapping("/attempts/{id}")
    Attempts.View get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return attempts.get(user(jwt), id);
    }

    @PutMapping("/attempts/{id}/answers/{index}")
    Attempts.View save(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @PathVariable int index,
                       @Valid @RequestBody Attempts.Response input) {
        return attempts.save(user(jwt), id, index, input);
    }

    @PostMapping("/attempts/{id}/submit")
    Attempts.View submit(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return attempts.submit(user(jwt), id);
    }

    @GetMapping("/reviews")
    List<Attempts.Report> pending(@AuthenticationPrincipal Jwt jwt) {
        return attempts.toReview(author(jwt));
    }

    @GetMapping("/reviews/{id}")
    Attempts.View review(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return attempts.review(author(jwt), id);
    }

    @PutMapping("/reviews/{id}/{index}")
    Attempts.View grade(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @PathVariable int index,
                        @Valid @RequestBody Attempts.Grade input) {
        return attempts.grade(author(jwt), id, index, input);
    }
}
