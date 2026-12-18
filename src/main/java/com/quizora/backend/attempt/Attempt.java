package com.quizora.backend.attempt;

import java.time.Instant;
import java.util.UUID;
import jakarta.persistence.*;

@Entity
@Table(name = "attempts")
class Attempt {
    @Id UUID id;
    UUID quizId;
    UUID versionId;
    UUID ownerId;
    UUID participantId;
    UUID assignmentId;
    Instant startedAt;
    Instant deadline;
    Instant submittedAt;
    @Column(columnDefinition = "text") String responses;

    protected Attempt() {}

    Attempt(UUID quiz, UUID version, UUID owner, UUID participant, UUID assignment, int seconds) {
        id = UUID.randomUUID();
        quizId = quiz;
        versionId = version;
        ownerId = owner;
        participantId = participant;
        assignmentId = assignment;
        startedAt = Instant.now();
        deadline = startedAt.plusSeconds(seconds);
        responses = "[]";
    }
}
