package com.quizora.backend.live;

import java.time.Instant;
import java.util.UUID;
import jakarta.persistence.*;

@Entity
@Table(name = "live_rooms")
class LiveRoom {
    @Id UUID id;
    UUID hostId;
    UUID versionId;
    String code;
    @Enumerated(EnumType.STRING) LiveRooms.State state;
    int questionIndex;
    int questionSeconds;
    Instant questionStarted;
    Instant deadline;
    Instant createdAt;
    long revision;

    protected LiveRoom() {}

    LiveRoom(UUID host, UUID version, int seconds) {
        id = UUID.randomUUID();
        hostId = host;
        versionId = version;
        code = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        state = LiveRooms.State.LOBBY;
        questionIndex = -1;
        questionSeconds = seconds;
        createdAt = Instant.now();
    }
}
