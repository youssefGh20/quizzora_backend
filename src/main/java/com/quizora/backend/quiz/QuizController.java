package com.quizora.backend.quiz;

import static com.quizora.backend.account.SecurityConfig.author;
import java.util.List;
import java.util.UUID;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class QuizController {
    private final Quizzes quizzes;

    public QuizController(Quizzes quizzes) {
        this.quizzes = quizzes;
    }

    @GetMapping("/library")
    List<Quizzes.Summary> library(@RequestParam(defaultValue = "") String q,
                                 @RequestParam(defaultValue = "") String subject,
                                 @RequestParam(required = false) QuizContent.Difficulty difficulty,
                                 @RequestParam(defaultValue = "false") boolean popular,
                                 @RequestParam(defaultValue = "0") int page) {
        return quizzes.library(q, subject, difficulty, popular, page);
    }

    @GetMapping("/library/share/{code}")
    Quizzes.Summary shared(@PathVariable String code) {
        return quizzes.shared(code);
    }

    @GetMapping("/quizzes")
    List<Quizzes.Draft> owned(@AuthenticationPrincipal Jwt jwt) {
        return quizzes.owned(author(jwt));
    }

    @PostMapping("/quizzes")
    @ResponseStatus(HttpStatus.CREATED)
    Quizzes.Draft create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody QuizContent input) {
        return quizzes.create(author(jwt), input);
    }

    @PutMapping("/quizzes/{id}")
    Quizzes.Draft update(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @Valid @RequestBody QuizContent input) {
        return quizzes.update(author(jwt), id, input);
    }

    @PostMapping("/quizzes/{id}/publication")
    Quizzes.Draft publish(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return quizzes.publish(author(jwt), id);
    }

    @DeleteMapping("/quizzes/{id}/publication")
    Quizzes.Draft unpublish(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return quizzes.unpublish(author(jwt), id);
    }

    @DeleteMapping("/quizzes/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        quizzes.delete(author(jwt), id);
    }
}
