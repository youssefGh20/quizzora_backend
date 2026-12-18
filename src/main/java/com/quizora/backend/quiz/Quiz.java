package com.quizora.backend.quiz;

import java.time.Instant;
import java.util.UUID;
import jakarta.persistence.*;

@Entity
@Table(name = "quizzes")
class Quiz {
    @Id UUID id;
    UUID ownerId;
    String shareCode;
    @Column(columnDefinition = "text") String draft;
    UUID publishedId;
    Instant updatedAt;

    protected Quiz() {}

    Quiz(UUID ownerId, String draft) {
        id = UUID.randomUUID();
        shareCode = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        this.ownerId = ownerId;
        this.draft = draft;
        updatedAt = Instant.now();
    }
}
