package com.quizora.backend.quiz;

import static com.quizora.backend.common.ApiErrors.*;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.quizora.backend.common.Snapshots;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class Quizzes {
    public record Summary(UUID id, String title, String subject, String description,
                          QuizContent.Difficulty difficulty, int durationSeconds, int maxAttempts, int questionCount) {}
    public record Draft(UUID id, String shareCode, boolean published, QuizContent content) {}
    public record Version(UUID id, UUID quizId, UUID ownerId, QuizContent content) {
        Summary summary() {
            return new Summary(quizId, content.title(), content.subject(), content.description(),
                    content.difficulty(), content.durationSeconds(), content.maxAttempts(), content.questions().size());
        }
    }

    private final EntityManager data;
    private final Snapshots json;

    public Quizzes(EntityManager data, Snapshots json) {
        this.data = data;
        this.json = json;
    }

    public Draft create(UUID owner, QuizContent input) {
        Quiz quiz = new Quiz(owner, json.write(input));
        data.persist(quiz);
        return draft(quiz);
    }

    @Transactional(readOnly = true)
    public List<Draft> owned(UUID owner) {
        return data.createQuery("from Quiz q where q.ownerId = :owner order by q.updatedAt desc", Quiz.class)
                .setParameter("owner", owner).getResultList().stream().map(this::draft).toList();
    }

    public Draft update(UUID owner, UUID id, QuizContent input) {
        Quiz quiz = own(owner, id, LockModeType.PESSIMISTIC_WRITE);
        quiz.draft = json.write(input);
        quiz.updatedAt = Instant.now();
        return draft(quiz);
    }

    public Draft appendQuestions(UUID owner, UUID id, List<QuizContent.Question> questions) {
        Quiz quiz = own(owner, id, LockModeType.PESSIMISTIC_WRITE);
        QuizContent current = json.read(quiz.draft, QuizContent.class);
        var combined = new java.util.ArrayList<>(current.questions());
        combined.addAll(questions);
        if (combined.size() > 100) throw invalid("Un quiz peut contenir jusqu’à 100 questions.");
        quiz.draft = json.write(new QuizContent(current.title(), current.subject(), current.description(),
                current.difficulty(), current.visibility(), current.durationSeconds(), current.maxAttempts(), combined));
        quiz.updatedAt = Instant.now();
        return draft(quiz);
    }

    public Draft publish(UUID owner, UUID id) {
        Quiz quiz = own(owner, id, LockModeType.PESSIMISTIC_WRITE);
        QuizContent snapshot = json.read(quiz.draft, QuizContent.class);
        snapshot.validatePublication();
        if (quiz.publishedId == null || !data.find(QuizVersion.class, quiz.publishedId).content.equals(quiz.draft)) {
            var version = new QuizVersion(quiz, snapshot);
            data.persist(version);
            data.flush();
            quiz.publishedId = version.id;
        }
        return draft(quiz);
    }

    public Draft unpublish(UUID owner, UUID id) {
        Quiz quiz = own(owner, id, LockModeType.PESSIMISTIC_WRITE);
        quiz.publishedId = null;
        return draft(quiz);
    }

    public void delete(UUID owner, UUID id) {
        Quiz quiz = own(owner, id, LockModeType.PESSIMISTIC_WRITE);
        if (quiz.publishedId != null) {
            quiz.publishedId = null;
            data.flush();
        }
        data.remove(quiz);
    }

    @Transactional(readOnly = true)
    public List<Summary> library(String search, String subject, QuizContent.Difficulty difficulty,
                                 boolean popular, int page) {
        if (page < 0 || page > 10_000) throw invalid("Page invalide.");
        String order = popular
                ? "(select count(a) from Attempt a where a.quizId = q.id and a.submittedAt is not null) desc, "
                : "";
        return data.createQuery("""
                select v from QuizVersion v join Quiz q on q.publishedId = v.id
                where v.visibility = :visibility and
                      (locate(:search, lower(v.title)) > 0 or locate(:search, lower(v.subject)) > 0)
                      and locate(:subject, lower(v.subject)) > 0
                      and (:difficulty is null or v.difficulty = :difficulty)
                order by
                """ + order + "v.publishedAt desc, v.id", QuizVersion.class)
                .setParameter("visibility", QuizContent.Visibility.PUBLIC)
                .setParameter("search", search.strip().toLowerCase(Locale.ROOT))
                .setParameter("subject", subject.strip().toLowerCase(Locale.ROOT))
                .setParameter("difficulty", difficulty)
                .setFirstResult(page * 30).setMaxResults(30).getResultList().stream()
                .map(v -> version(v).summary()).toList();
    }

    @Transactional(readOnly = true)
    public Summary shared(String code) {
        Quiz quiz = data.createQuery("from Quiz q where q.shareCode = :code and q.publishedId is not null", Quiz.class)
                .setParameter("code", code.strip().toLowerCase(Locale.ROOT)).getResultStream()
                .findFirst().orElseThrow(() -> missing());
        return byId(quiz.publishedId).summary();
    }

    @Transactional(readOnly = true)
    public Version accessible(UUID id, UUID actor, String code) {
        Quiz quiz = data.find(Quiz.class, id);
        if (quiz == null || quiz.publishedId == null) throw missing();
        Version version = byId(quiz.publishedId);
        if (version.content.visibility() == QuizContent.Visibility.PRIVATE
                && !quiz.ownerId.equals(actor) && !quiz.shareCode.equalsIgnoreCase(code)) throw missing();
        return version;
    }

    @Transactional(readOnly = true)
    public Version ownedPublication(UUID id, UUID owner) {
        Quiz quiz = own(owner, id, LockModeType.NONE);
        if (quiz.publishedId == null) throw conflict("Publiez le quiz pour continuer.");
        return byId(quiz.publishedId);
    }

    @Transactional(readOnly = true)
    public Version byId(UUID versionId) {
        if (versionId == null) throw missing();
        QuizVersion version = data.find(QuizVersion.class, versionId);
        if (version == null) throw missing();
        return version(version);
    }

    private Quiz own(UUID owner, UUID id, LockModeType lock) {
        Quiz quiz = data.find(Quiz.class, id, lock);
        if (quiz == null || !quiz.ownerId.equals(owner)) throw missing();
        return quiz;
    }

    private Version version(QuizVersion version) {
        Quiz quiz = data.find(Quiz.class, version.quizId);
        return new Version(version.id, version.quizId, quiz.ownerId, json.read(version.content, QuizContent.class));
    }

    private Draft draft(Quiz quiz) {
        return new Draft(quiz.id, quiz.shareCode, quiz.publishedId != null, json.read(quiz.draft, QuizContent.class));
    }
}
