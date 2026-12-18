package com.quizora.backend.attempt;

import static com.quizora.backend.common.ApiErrors.*;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.quizora.backend.account.Accounts;
import com.quizora.backend.common.Snapshots;
import com.quizora.backend.group.Groups;
import com.quizora.backend.quiz.QuizContent;
import com.quizora.backend.quiz.Quizzes;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.validation.constraints.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class Attempts {
    public enum Status { ACTIVE, PENDING_REVIEW, COMPLETED }
    public record Start(@Size(max = 16) String code, UUID assignmentId) {}
    public record Response(@NotNull @Size(max = 8) Set<@NotNull @Min(0) Integer> choices,
                           @Size(max = 4000) String text) {}
    public record Grade(@NotNull @Min(0) @Max(100) Integer points, @Size(max = 1000) String feedback) {}
    public record Mark(int index, Response response, Integer points, String feedback, UUID reviewer, Instant reviewedAt) {}
    public record Summary(UUID id, UUID quizId, UUID assignmentId, String title, UUID participantId,
                          Status status, Integer score, int maxScore, Instant startedAt, Instant submittedAt) {}
    public record View(Summary result, Instant deadline, Instant serverTime, List<QuizContent.QuestionView> questions, List<Mark> answers) {}
    public record Report(Summary result, String participant) {}

    private final EntityManager data;
    private final Snapshots json;
    private final Accounts accounts;
    private final Quizzes quizzes;
    private final Groups groups;

    public Attempts(EntityManager data, Snapshots json, Accounts accounts, Quizzes quizzes, Groups groups) {
        this.data = data;
        this.json = json;
        this.accounts = accounts;
        this.quizzes = quizzes;
        this.groups = groups;
    }

    public View start(UUID participant, UUID quizId, Start input) {
        accounts.lock(participant);
        UUID assignment = input.assignmentId();
        var version = assignment == null ? quizzes.accessible(quizId, participant, input.code())
                : groups.versionFor(assignment, participant);
        if (!version.quizId().equals(quizId)) throw missing();
        String scope = assignment == null ? "a.assignmentId is null" : "a.assignmentId = :assignment";
        var query = data.createQuery("""
                from Attempt a where a.participantId = :participant and a.quizId = :quiz and
                """ + scope + " order by a.startedAt desc", Attempt.class)
                .setParameter("participant", participant).setParameter("quiz", quizId)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE);
        if (assignment != null) query.setParameter("assignment", assignment);
        var previous = query.getResultList();
        for (Attempt attempt : previous) {
            if (attempt.submittedAt == null) {
                var snapshot = quizzes.byId(attempt.versionId).content();
                closeIfExpired(attempt, snapshot);
                if (attempt.submittedAt == null) return view(attempt, snapshot);
            }
        }
        if (previous.size() >= version.content().maxAttempts()) throw conflict("Nombre de tentatives atteint.");
        var attempt = new Attempt(quizId, version.id(), version.ownerId(), participant, assignment,
                version.content().durationSeconds());
        data.persist(attempt);
        return view(attempt, version.content());
    }

    public View save(UUID participant, UUID id, int index, Response response) {
        Attempt attempt = own(participant, id);
        QuizContent content = quizzes.byId(attempt.versionId).content();
        if (attempt.submittedAt != null || !Instant.now().isBefore(attempt.deadline)) {
            throw conflict("La tentative est clôturée.");
        }
        var question = question(content, index);
        if (question.type() == QuizContent.Type.MCQ) {
            if (response.text() != null || response.choices().stream().anyMatch(choice -> choice >= question.choices().size())) {
                throw invalid("Choix de réponse invalide.");
            }
        } else if (!response.choices().isEmpty()) {
            throw invalid("Une réponse ouverte attend du texte.");
        }
        replace(attempt, new Mark(index, response, null, null, null, null));
        return view(attempt, content);
    }

    public View submit(UUID participant, UUID id) {
        Attempt attempt = own(participant, id);
        QuizContent content = quizzes.byId(attempt.versionId).content();
        if (attempt.submittedAt == null) finish(attempt, content);
        return view(attempt, content);
    }

    public View get(UUID participant, UUID id) {
        Attempt attempt = own(participant, id);
        QuizContent content = quizzes.byId(attempt.versionId).content();
        closeIfExpired(attempt, content);
        return view(attempt, content);
    }

    @Transactional(readOnly = true)
    public List<Summary> history(UUID participant) {
        return list("a.participantId = :actor", participant).stream()
                .map(a -> summary(a, quizzes.byId(a.versionId).content(), marks(a))).toList();
    }

    @Transactional(readOnly = true)
    public List<Report> toReview(UUID owner) {
        return list("a.ownerId = :actor and a.submittedAt is not null", owner).stream()
                .filter(a -> marks(a).stream().anyMatch(mark -> mark.points == null))
                .map(this::report).toList();
    }

    @Transactional(readOnly = true)
    public View review(UUID owner, UUID id) {
        Attempt attempt = reviewable(owner, id, LockModeType.NONE);
        return view(attempt, quizzes.byId(attempt.versionId).content());
    }

    public View grade(UUID owner, UUID id, int index, Grade grade) {
        Attempt attempt = reviewable(owner, id, LockModeType.PESSIMISTIC_WRITE);
        QuizContent content = quizzes.byId(attempt.versionId).content();
        var question = question(content, index);
        if (question.type() != QuizContent.Type.OPEN || grade.points > question.points()) throw invalid("Note invalide.");
        Mark mark = marks(attempt).stream().filter(answer -> answer.index == index && answer.points == null)
                .findFirst().orElseThrow(() -> conflict("Cette réponse ne nécessite plus de correction."));
        replace(attempt, new Mark(index, mark.response, grade.points, grade.feedback, owner, Instant.now()));
        return view(attempt, content);
    }

    @Transactional(readOnly = true)
    public List<Report> reportFor(UUID teacher, UUID group) {
        List<UUID> ids = groups.assignmentIds(teacher, group);
        if (ids.isEmpty()) return List.of();
        return data.createQuery("""
                from Attempt a where a.assignmentId in :ids and a.submittedAt is not null order by a.submittedAt desc
                """, Attempt.class).setParameter("ids", ids).getResultList().stream().map(this::report).toList();
    }

    @Scheduled(fixedDelay = 2000)
    public void expire() {
        var expired = data.createQuery("""
                from Attempt a where a.submittedAt is null and a.deadline <= :now order by a.deadline, a.id
                """, Attempt.class).setParameter("now", Instant.now())
                .setMaxResults(50).setLockMode(LockModeType.PESSIMISTIC_WRITE).getResultList();
        expired.forEach(a -> closeIfExpired(a, quizzes.byId(a.versionId).content()));
    }

    private void closeIfExpired(Attempt attempt, QuizContent content) {
        if (attempt.submittedAt == null && !Instant.now().isBefore(attempt.deadline)) finish(attempt, content);
    }

    private void finish(Attempt attempt, QuizContent content) {
        var saved = marks(attempt).stream().collect(java.util.stream.Collectors.toMap(Mark::index, Mark::response));
        List<Mark> corrected = new ArrayList<>();
        for (int i = 0; i < content.questions().size(); i++) {
            var question = content.questions().get(i);
            Response response = saved.getOrDefault(i, new Response(Set.of(), null));
            Integer points = 0;
            if (question.type() == QuizContent.Type.MCQ) {
                points = question.accepts(response.choices()) ? question.points() : 0;
            } else if (response.text() != null && !response.text().isBlank()) {
                points = null;
            }
            corrected.add(new Mark(i, response, points, null, null, null));
        }
        attempt.responses = json.write(corrected);
        Instant now = Instant.now();
        attempt.submittedAt = now.isAfter(attempt.deadline) ? attempt.deadline : now;
    }

    private View view(Attempt attempt, QuizContent content) {
        var questions = new ArrayList<QuizContent.QuestionView>();
        for (int i = 0; i < content.questions().size(); i++) questions.add(content.questions().get(i).view(i));
        List<Mark> marks = marks(attempt);
        return new View(summary(attempt, content, marks), attempt.deadline, Instant.now(), questions, marks);
    }

    private Summary summary(Attempt attempt, QuizContent content, List<Mark> marks) {
        Status status = attempt.submittedAt == null ? Status.ACTIVE
                : marks.stream().anyMatch(mark -> mark.points == null) ? Status.PENDING_REVIEW : Status.COMPLETED;
        Integer score = status == Status.ACTIVE ? null : marks.stream().map(Mark::points)
                .filter(java.util.Objects::nonNull).mapToInt(Integer::intValue).sum();
        int max = content.questions().stream().mapToInt(QuizContent.Question::points).sum();
        return new Summary(attempt.id, attempt.quizId, attempt.assignmentId, content.title(), attempt.participantId,
                status, score, max, attempt.startedAt, attempt.submittedAt);
    }

    private Report report(Attempt attempt) {
        return new Report(summary(attempt, quizzes.byId(attempt.versionId).content(), marks(attempt)),
                accounts.get(attempt.participantId).name());
    }

    private List<Mark> marks(Attempt attempt) {
        return Arrays.asList(json.read(attempt.responses, Mark[].class));
    }

    private void replace(Attempt attempt, Mark mark) {
        List<Mark> answers = new ArrayList<>(marks(attempt));
        answers.removeIf(existing -> existing.index == mark.index);
        answers.add(mark);
        attempt.responses = json.write(answers);
    }

    private QuizContent.Question question(QuizContent content, int index) {
        if (index < 0 || index >= content.questions().size()) throw missing();
        return content.questions().get(index);
    }

    private Attempt own(UUID actor, UUID id) {
        Attempt attempt = data.find(Attempt.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (attempt == null || !attempt.participantId.equals(actor)) throw missing();
        return attempt;
    }

    private Attempt reviewable(UUID actor, UUID id, LockModeType lock) {
        Attempt attempt = data.find(Attempt.class, id, lock);
        if (attempt == null || !attempt.ownerId.equals(actor) || attempt.submittedAt == null) throw missing();
        return attempt;
    }

    private List<Attempt> list(String filter, UUID actor) {
        return data.createQuery("from Attempt a where " + filter + " order by a.startedAt desc", Attempt.class)
                .setParameter("actor", actor).getResultList();
    }
}
