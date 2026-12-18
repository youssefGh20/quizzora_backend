package com.quizora.backend.account;

import java.util.UUID;
import jakarta.persistence.*;
import com.quizora.backend.account.Accounts.Role;

@Entity
@Table(name = "accounts")
class Account {
    @Id
    UUID id;
    String email;
    String name;
    String passwordHash;
    @Enumerated(EnumType.STRING)
    Role role;

    protected Account() {}

    Account(String email, String name, String passwordHash, Role role) {
        id = UUID.randomUUID();
        this.email = email;
        this.name = name;
        this.passwordHash = passwordHash;
        this.role = role;
    }
}
