package com.quizora.backend.quiz;

import static com.quizora.backend.common.ApiErrors.invalid;
import java.util.List;
import java.util.Set;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

public record QuizContent(
        @NotBlank @Size(max = 120) String title,
        @NotBlank @Size(max = 80) String subject,
        @NotNull @Size(max = 2000) String description,
        @NotNull Difficulty difficulty,
        @NotNull Visibility visibility,
        @Min(10) @Max(7200) int durationSeconds,
        @Min(1) @Max(50) int maxAttempts,
        @NotNull @Size(max = 100) List<@NotNull @Valid Question> questions) {
    public enum Difficulty { EASY, MEDIUM, HARD }
    public enum Visibility { PUBLIC, PRIVATE }
    public enum Type { MCQ, OPEN }
    public record Question(@NotBlank @Size(max = 1500) String prompt,
                           @NotNull Type type,
                           @NotNull @Size(max = 8) List<@NotBlank @Size(max = 500) String> choices,
                           @NotNull @Size(max = 8) Set<@NotNull @Min(0) Integer> correct,
                           @Min(1) @Max(100) int points) {
        public void validatePublication() {
            if (type == Type.MCQ) {
                if (choices.size() < 2 || choices.stream().map(String::strip).distinct().count() != choices.size()
                        || correct.isEmpty() || correct.stream().anyMatch(i -> i < 0 || i >= choices.size())) {
                    throw invalid("Un QCM exige au moins deux choix distincts et des réponses valides.");
                }
            } else if (!choices.isEmpty() || !correct.isEmpty()) {
                throw invalid("Une question ouverte ne comporte pas de choix.");
            }
        }

        public QuestionView view(int index) {
            return new QuestionView(index, prompt, type, choices, points);
        }

        public boolean accepts(Set<Integer> selected) {
            return type == Type.MCQ && correct.equals(selected);
        }
    }
    public record QuestionView(int index, String prompt, Type type, List<String> choices, int points) {}

    public void validatePublication() {
        if (questions.isEmpty()) throw invalid("Ajoutez au moins une question avant de publier.");
        questions.forEach(Question::validatePublication);
    }
}
