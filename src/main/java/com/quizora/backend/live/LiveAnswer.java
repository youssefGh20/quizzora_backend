package com.quizora.backend.live;

import java.util.UUID;
import jakarta.persistence.*;

@Entity
@Table(name = "live_answers")
class LiveAnswer {
    @Id UUID id;
    UUID roomId;
    UUID playerId;
    int questionIndex;
    int points;

    protected LiveAnswer() {}

    LiveAnswer(UUID room, UUID player, int index, int points) {
        id = UUID.randomUUID();
        roomId = room;
        playerId = player;
        questionIndex = index;
        this.points = points;
    }
}
