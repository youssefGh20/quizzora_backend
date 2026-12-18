package com.quizora.backend.group;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import jakarta.persistence.*;

@Entity
@Table(name = "study_groups")
class StudyGroup {
    @Id UUID id;
    UUID teacherId;
    String name;
    @ElementCollection
    @CollectionTable(name = "group_members", joinColumns = @JoinColumn(name = "group_id"))
    @Column(name = "member_id")
    Set<UUID> members = new HashSet<>();

    protected StudyGroup() {}

    StudyGroup(UUID teacher, String name) {
        id = UUID.randomUUID();
        teacherId = teacher;
        this.name = name;
    }
}
