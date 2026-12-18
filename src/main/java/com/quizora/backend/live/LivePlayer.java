package com.quizora.backend.live;

import java.util.UUID;
import jakarta.persistence.*;

@Entity
@Table(name = "live_players")
class LivePlayer {
    @Id UUID id;
    UUID roomId;
    UUID accountId;
    String name;

    protected LivePlayer() {}

    LivePlayer(UUID room, UUID account, String name) {
        id = UUID.randomUUID();
        roomId = room;
        accountId = account;
        this.name = name;
    }
}
