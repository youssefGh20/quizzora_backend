package com.quizora.backend.assistance;

import java.time.Instant;
import java.util.UUID;
import jakarta.persistence.*;

@Entity
@Table(name = "question_proposals")
class Proposal {
    @Id UUID id = UUID.randomUUID();
    UUID ownerId;
    @Enumerated(EnumType.STRING) Proposals.Source source;
    String reference;
    int questionCount;
    Instant expiresAt;
    Instant approvedAt;
    UUID quizId;

    protected Proposal() {}

    Proposal(UUID owner, Proposals.Source source, String reference, int questionCount) {
        ownerId = owner;
        this.source = source;
        this.reference = reference;
        this.questionCount = questionCount;
        expiresAt = Instant.now().plusSeconds(86400);
    }
}
