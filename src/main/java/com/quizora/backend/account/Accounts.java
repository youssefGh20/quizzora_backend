package com.quizora.backend.account;

import static com.quizora.backend.common.ApiErrors.*;

import java.util.Locale;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional
public class Accounts {
    public enum Role { PARTICIPANT, CREATOR, TEACHER }
    public record Profile(UUID id, String email, String name, Role role) {}
    public record Registration(@NotBlank @Email @Size(max = 254) String email,
                               @NotBlank @Size(max = 80) String name,
                               @NotBlank @Size(min = 10, max = 72) String password,
                               @NotNull Role role) {}
    public record Login(@NotBlank @Email @Size(max = 254) String email,
                        @NotBlank @Size(max = 72) String password) {}
    public record Update(@NotBlank @Size(max = 80) String name) {}

    private final EntityManager data;
    private final PasswordEncoder passwords;
    private final String dummyHash;

    public Accounts(EntityManager data, PasswordEncoder passwords) {
        this.data = data;
        this.passwords = passwords;
        this.dummyHash = passwords.encode(UUID.randomUUID().toString());
    }

    public Profile register(Registration request) {
        if (request.role() == Role.TEACHER) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Le rôle Enseignant est attribué par un administrateur.");
        }
        return create(request);
    }

    public Profile registerDemoTeacher(String email, String name, String password) {
        return create(new Registration(email, name, password, Role.TEACHER));
    }

    private Profile create(Registration request) {
        if (request.password().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72) {
            throw invalid("Le mot de passe doit tenir dans 72 octets UTF-8.");
        }
        String email = normalize(request.email());
        if (byEmail(email) != null) throw conflict("Cette adresse est déjà inscrite.");
        var account = new Account(email, request.name().strip(), passwords.encode(request.password()), request.role());
        data.persist(account);
        return profile(account);
    }

    @Transactional(readOnly = true)
    public Profile login(Login request) {
        Account account = byEmail(normalize(request.email()));
        boolean valid = request.password().getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 72
                && passwords.matches(request.password(), account == null ? dummyHash : account.passwordHash);
        if (account == null || !valid) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Identifiants incorrects.");
        }
        return profile(account);
    }

    @Transactional(readOnly = true)
    public Profile get(UUID id) {
        return profile(require(id));
    }

    @Transactional(readOnly = true)
    public Profile findEmail(String email) {
        Account account = byEmail(normalize(email));
        if (account == null) throw missing();
        return profile(account);
    }

    public Profile update(UUID id, Update update) {
        Account account = require(id);
        account.name = update.name().strip();
        return profile(account);
    }

    @Transactional(readOnly = true)
    public boolean emailExists(String email) {
        return byEmail(normalize(email)) != null;
    }

    public void lock(UUID id) {
        if (data.find(Account.class, id, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE) == null) throw missing();
    }

    private Account require(UUID id) {
        Account account = data.find(Account.class, id);
        if (account == null) throw missing();
        return account;
    }

    private Account byEmail(String email) {
        return data.createQuery("from Account a where a.email = :email", Account.class)
                .setParameter("email", email).getResultStream().findFirst().orElse(null);
    }

    private static String normalize(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }

    private static Profile profile(Account account) {
        return new Profile(account.id, account.email, account.name, account.role);
    }
}
