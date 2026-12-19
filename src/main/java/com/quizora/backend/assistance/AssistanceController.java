package com.quizora.backend.assistance;

import static com.quizora.backend.account.SecurityConfig.author;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import com.quizora.backend.quiz.QuizContent;
import com.quizora.backend.quiz.Quizzes;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/assistance")
class AssistanceController {
    private final Proposals proposals;
    private final ExcelQuestions excel;
    private final PdfSource pdf;
    private final QuestionGeneration generation;

    AssistanceController(Proposals proposals, ExcelQuestions excel, PdfSource pdf, QuestionGeneration generation) {
        this.proposals = proposals;
        this.excel = excel;
        this.pdf = pdf;
        this.generation = generation;
    }

    @GetMapping
    Map<String, Boolean> status(@AuthenticationPrincipal Jwt jwt) {
        author(jwt);
        return Map.of("aiEnabled", generation.enabled());
    }

    @GetMapping("/excel/template")
    ResponseEntity<byte[]> template(@AuthenticationPrincipal Jwt jwt) throws IOException {
        author(jwt);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(ExcelQuestions.MIME))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"quizora-questions.xlsx\"")
                .body(excel.template());
    }

    @PostMapping(path = "/excel/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    Proposals.Preview preview(@AuthenticationPrincipal Jwt jwt, @RequestParam MultipartFile file) {
        return excel.read(author(jwt), file);
    }

    @PostMapping("/ai/theme")
    Proposals.Preview theme(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody QuestionGeneration.Theme input) {
        return generation.generate(author(jwt), Proposals.Source.AI_THEME, input.theme(), input.theme(),
                input.count(), input.difficulty(), input.language());
    }

    @PostMapping("/ai/quiz")
    QuizContent quiz(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody QuestionGeneration.QuizRequest input) {
        author(jwt);
        return generation.generateQuiz(input);
    }

    @PostMapping(path = "/ai/pdf", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    Proposals.Preview pdf(@AuthenticationPrincipal Jwt jwt, @RequestParam MultipartFile file, @RequestParam int count,
                          @RequestParam QuizContent.Difficulty difficulty, @RequestParam String language) {
        UUID owner = author(jwt);
        generation.requireEnabled();
        var extract = pdf.read(file);
        return generation.generate(owner, Proposals.Source.AI_PDF, extract.filename(), extract.text(), count, difficulty, language);
    }

    @PostMapping("/proposals/{id}/approve")
    Quizzes.Draft approve(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                         @Valid @RequestBody Proposals.Approval input) {
        return proposals.approve(author(jwt), id, input);
    }
}
