package com.quizora.backend.demo;

import java.util.List;
import jakarta.persistence.EntityManager;
import java.util.Set;

import com.quizora.backend.account.Accounts;
import com.quizora.backend.group.Groups;
import com.quizora.backend.quiz.QuizContent;
import com.quizora.backend.quiz.Quizzes;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;


@Component
public class DemoData implements ApplicationRunner {
    private static final String TEACHER = "enseignant@demo.quizora.test";
    private static final String LEARNER = "participant@demo.quizora.test";
    private final EntityManager data;
    private final Accounts accounts;
    private final Quizzes quizzes;
    private final Groups groups;
    private final String password;

    public DemoData(EntityManager data, Accounts accounts, Quizzes quizzes, Groups groups,
                    @Value("${quizora.demo-password}") String password) {
        this.data = data;
        this.accounts = accounts;
        this.quizzes = quizzes;
        this.groups = groups;
        this.password = password;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments arguments) {
        if (password.isBlank()) return;
        if (password.length() < 10 || password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72) {
            throw new IllegalArgumentException("QUIZORA_DEMO_PASSWORD doit contenir au moins 10 caractères et au plus 72 octets.");
        }
        if (accounts.emailExists(TEACHER) || accounts.emailExists(LEARNER)) return;
        var teacher = accounts.registerDemoTeacher(TEACHER, "Othmane Alami", password);
        accounts.register(new Accounts.Registration(LEARNER, "Participant Démo", password, Accounts.Role.PARTICIPANT));
        var live = quizzes.create(teacher.id(), new QuizContent("Les bases de la logique", "Mathématiques",
                "Deux QCM pour découvrir le mode individuel ou animer une compétition.",
                QuizContent.Difficulty.EASY, QuizContent.Visibility.PUBLIC, 90, 4, List.of(
                new QuizContent.Question("Quels nombres sont pairs ?", QuizContent.Type.MCQ,
                        List.of("2", "3", "4", "7"), Set.of(0, 2), 1),
                new QuizContent.Question("Quel nombre vient après 12 ?", QuizContent.Type.MCQ,
                        List.of("11", "13", "21"), Set.of(1), 1))));
        data.flush();
        quizzes.publish(teacher.id(), live.id());
        var practice = quizzes.create(teacher.id(), new QuizContent("Formuler une explication", "Mathématiques",
                "Un exercice de raisonnement avec correction manuelle.",
                QuizContent.Difficulty.MEDIUM, QuizContent.Visibility.PRIVATE, 180, 2, List.of(
                new QuizContent.Question("Pourquoi la somme de deux nombres pairs est-elle paire ?",
                        QuizContent.Type.OPEN, List.of(), Set.of(), 4))));
        data.flush();
        quizzes.publish(teacher.id(), practice.id());
        var group = groups.create(teacher.id(), new Groups.Name("Classe de démonstration"));
        data.flush();
        groups.addMember(teacher.id(), group.id(), new Groups.Member(LEARNER));
        groups.assign(teacher.id(), group.id(), new Groups.Assign(practice.id()));
    }
}
