package com.quizora.backend.group;

import java.util.UUID;
import jakarta.persistence.*;

@Entity
@Table(name = "assignments")
class Assignment {
    @Id UUID id;
    UUID groupId;
    UUID versionId;

    protected Assignment() {}

    Assignment(UUID group, UUID version) {
        id = UUID.randomUUID();
        groupId = group;
        versionId = version;
    }
}
