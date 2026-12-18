package com.quizora.backend.group;

import static com.quizora.backend.account.SecurityConfig.*;
import java.util.List;
import java.util.UUID;

import com.quizora.backend.account.Accounts;
import com.quizora.backend.attempt.Attempts;
import static com.quizora.backend.common.ApiErrors.forbidden;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class GroupController {
    private final Groups groups;
    private final Attempts attempts;
    private final Accounts accounts;

    public GroupController(Groups groups, Attempts attempts, Accounts accounts) {
        this.groups = groups;
        this.attempts = attempts;
        this.accounts = accounts;
    }

    @GetMapping("/groups")
    List<Groups.View> owned(@AuthenticationPrincipal Jwt jwt) {
        return groups.owned(verifiedTeacher(jwt));
    }

    @PostMapping("/groups")
    Groups.View create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Groups.Name input) {
        return groups.create(verifiedTeacher(jwt), input);
    }

    @PostMapping("/groups/{id}/members")
    Groups.View add(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @Valid @RequestBody Groups.Member input) {
        return groups.addMember(verifiedTeacher(jwt), id, input);
    }

    @PostMapping("/groups/{id}/assignments")
    Groups.View assign(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @Valid @RequestBody Groups.Assign input) {
        return groups.assign(verifiedTeacher(jwt), id, input);
    }

    @GetMapping("/assignments")
    List<Groups.Task> assigned(@AuthenticationPrincipal Jwt jwt) {
        return groups.assignedTo(user(jwt));
    }

    @GetMapping("/groups/{id}/results")
    List<Attempts.Report> results(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return attempts.reportFor(verifiedTeacher(jwt), id);
    }

    @GetMapping("/groups/{id}/results.csv")
    ResponseEntity<String> export(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        var csv = new StringBuilder("participant,quiz,statut,score,maximum,soumission\r\n");
        for (var row : results(jwt, id)) {
            var result = row.result();
            csv.append(cell(row.participant())).append(',').append(cell(result.title())).append(',')
                    .append(result.status()).append(',').append(result.score()).append(',')
                    .append(result.maxScore()).append(',').append(result.submittedAt()).append("\r\n");
        }
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_TYPE, "text/csv; charset=UTF-8")
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"quizora-resultats.csv\"")
                .body(csv.toString());
    }

    private UUID verifiedTeacher(Jwt jwt) {
        UUID id = teacher(jwt);
        if (accounts.get(id).role() != Accounts.Role.TEACHER) throw forbidden();
        return id;
    }

    private static String cell(String value) {
        if (value.stripLeading().matches("(?s)^[=+@-].*") || value.startsWith("\t") || value.startsWith("\r")) {
            value = "'" + value;
        }
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }
}
