package com.quizora.backend.quiz;

import java.time.Instant;
import java.util.UUID;
import jakarta.persistence.*;

@Entity
@Table(name = "quiz_versions")
class QuizVersion {
    @Id UUID id;
    UUID quizId;
    String title;
    String subject;
    @Enumerated(EnumType.STRING) QuizContent.Difficulty difficulty;
    @Enumerated(EnumType.STRING) QuizContent.Visibility visibility;
    @Column(columnDefinition = "text") String content;
    Instant publishedAt;

    protected QuizVersion() {}

    QuizVersion(Quiz quiz, QuizContent snapshot) {
        id = UUID.randomUUID();
        quizId = quiz.id;
        title = snapshot.title();
        subject = snapshot.subject();
        difficulty = snapshot.difficulty();
        visibility = snapshot.visibility();
        content = quiz.draft;
        publishedAt = Instant.now();
    }
}
