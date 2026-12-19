package com.quizora.backend.live;

import static com.quizora.backend.common.ApiErrors.*;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import com.quizora.backend.account.Accounts;
import com.quizora.backend.quiz.QuizContent;
import com.quizora.backend.quiz.Quizzes;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.validation.constraints.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class LiveRooms {
    public enum State { LOBBY, ACTIVE, REVEAL, FINISHED, CANCELLED }
    public record Create(@NotNull UUID quizId, @Min(5) @Max(180) int questionSeconds) {}
    public record Join(@NotBlank @Pattern(regexp = "[a-fA-F0-9]{8}") String code) {}
    public record Answer(@NotNull @Min(0) Integer questionIndex, @NotEmpty @Size(max = 8) Set<@NotNull @Min(0) Integer> choices) {}
    public record Rank(UUID participantId, String name, int rank, int score, Integer lastPoints) {}
    public record Room(UUID id, UUID hostId, String code, String title, State state, int questionIndex, int totalQuestions, int questionSeconds,
                       Instant deadline, Instant serverTime, long revision, QuizContent.QuestionView question,
                       List<Rank> leaderboard) {}
    public record RoomSummary(UUID id, String code, String title, State state) {}
    public record Changed(Room room) {}

    private final EntityManager data;
    private final Quizzes quizzes;
    private final Accounts accounts;
    private final ApplicationEventPublisher events;

    public LiveRooms(EntityManager data, Quizzes quizzes, Accounts accounts, ApplicationEventPublisher events) {
        this.data = data;
        this.quizzes = quizzes;
        this.accounts = accounts;
        this.events = events;
    }

    public Room create(UUID host, Create input) {
        var version = quizzes.ownedPublication(input.quizId(), host);
        if (version.content().questions().stream().anyMatch(q -> q.type() != QuizContent.Type.MCQ)) {
            throw invalid("Le mode direct exige un quiz composé de QCM.");
        }
        var room = new LiveRoom(host, version.id(), input.questionSeconds());
        data.persist(room);
        return view(room, version.content());
    }

    public Room join(UUID actor, Join input) {
        var room = data.createQuery("from LiveRoom r where r.code = :code", LiveRoom.class)
                .setParameter("code", input.code().toLowerCase(Locale.ROOT))
                .setLockMode(LockModeType.PESSIMISTIC_WRITE).getResultStream().findFirst().orElseThrow(() -> missing());
        QuizContent content = content(room);
        if (room.hostId.equals(actor) || player(room.id, actor) != null) return view(room, content);
        if (room.state != State.LOBBY || Instant.now().isAfter(room.createdAt.plus(Duration.ofHours(2)))) {
            throw conflict("Ce salon ne peut plus être rejoint.");
        }
        if (players(room.id).size() >= 100) throw conflict("Le salon est complet.");
        data.persist(new LivePlayer(room.id, actor, accounts.get(actor).name()));
        return changed(room, content);
    }

    @Transactional(readOnly = true)
    public Room read(UUID actor, UUID id) {
        var room = find(id, LockModeType.NONE);
        if (!room.hostId.equals(actor) && player(id, actor) == null) throw missing();
        return view(room, content(room));
    }

    @Transactional(readOnly = true)
    public List<RoomSummary> history(UUID actor) {
        return data.createQuery("""
                from LiveRoom r where r.hostId = :actor or exists
                (select 1 from LivePlayer p where p.roomId = r.id and p.accountId = :actor)
                order by r.createdAt desc
                """, LiveRoom.class).setParameter("actor", actor).setMaxResults(100).getResultList().stream()
                .map(room -> new RoomSummary(room.id, room.code, content(room).title(), room.state)).toList();
    }

    public Room next(UUID actor, UUID id) {
        var room = host(actor, id);
        var content = content(room);
        if (room.state != State.LOBBY && room.state != State.ACTIVE && room.state != State.REVEAL) {
            throw conflict("Transition indisponible.");
        }
        if (room.state == State.LOBBY && (players(id).isEmpty()
                || Instant.now().isAfter(room.createdAt.plus(Duration.ofHours(2))))) {
            throw conflict("Le salon doit être ouvert et comporter un participant.");
        }
        if (room.questionIndex + 1 >= content.questions().size()) {
            room.state = State.FINISHED;
            room.deadline = null;
        } else {
            room.questionIndex++;
            room.state = State.ACTIVE;
            room.questionStarted = Instant.now();
            room.deadline = room.questionStarted.plusSeconds(room.questionSeconds);
        }
        return changed(room, content);
    }

    public Room cancel(UUID actor, UUID id) {
        var room = host(actor, id);
        if (room.state == State.FINISHED || room.state == State.CANCELLED) throw conflict("Le salon est déjà clôturé.");
        room.state = State.CANCELLED;
        return changed(room, content(room));
    }

    public void answer(UUID actor, UUID id, Answer input) {
        var room = find(id, LockModeType.PESSIMISTIC_WRITE);
        var player = player(id, actor);
        if (player == null) throw missing();
        Instant received = Instant.now();
        if (room.state != State.ACTIVE || room.questionIndex != input.questionIndex() || !received.isBefore(room.deadline)) {
            throw conflict("Cette question est clôturée ou indisponible.");
        }
        var question = content(room).questions().get(room.questionIndex);
        if (input.choices().stream().anyMatch(choice -> choice >= question.choices().size())) throw invalid("Choix invalide.");
        boolean duplicate = data.createQuery("""
                select count(a) from LiveAnswer a where a.playerId = :player and a.questionIndex = :index
                """, Long.class).setParameter("player", player.id).setParameter("index", room.questionIndex)
                .getSingleResult() > 0;
        if (duplicate) throw conflict("La réponse est déjà enregistrée.");
        long elapsed = Duration.between(room.questionStarted, received).toMillis();
        int points = score(question.accepts(input.choices()), elapsed, room.questionSeconds * 1000L);
        data.persist(new LiveAnswer(id, player.id, room.questionIndex, points));
    }

    static int score(boolean correct, long elapsed, long duration) {
        return correct ? (int) Math.round(1000 - 500.0 * Math.clamp(elapsed, 0, duration) / duration) : 0;
    }

    @Scheduled(fixedDelay = 250)
    public void closeElapsed() {
        var rooms = data.createQuery("""
                from LiveRoom r where r.state = :active and r.deadline <= :now order by r.deadline, r.id
                """, LiveRoom.class).setParameter("active", State.ACTIVE).setParameter("now", Instant.now())
                .setMaxResults(50).setLockMode(LockModeType.PESSIMISTIC_WRITE).getResultList();
        for (var room : rooms) {
            room.state = State.REVEAL;
            changed(room, content(room));
        }
    }

    private Room changed(LiveRoom room, QuizContent content) {
        room.revision++;
        Room view = view(room, content);
        events.publishEvent(new Changed(view));
        return view;
    }

    private Room view(LiveRoom room, QuizContent content) {
        var totals = new HashMap<UUID, Integer>();
        var current = new HashMap<UUID, Integer>();
        if (room.questionIndex >= 0 && room.state != State.CANCELLED) {
            int visibleIndex = room.state == State.ACTIVE ? room.questionIndex - 1 : room.questionIndex;
            data.createQuery("""
                    from LiveAnswer a where a.roomId = :room and a.questionIndex <= :index
                    """, LiveAnswer.class).setParameter("room", room.id).setParameter("index", visibleIndex)
                    .getResultList().forEach(answer -> {
                        totals.merge(answer.playerId, answer.points, Integer::sum);
                        if (answer.questionIndex == room.questionIndex) current.put(answer.playerId, answer.points);
                    });
        }
        var players = players(room.id).stream().sorted(Comparator
                .<LivePlayer>comparingInt(player -> totals.getOrDefault(player.id, 0)).reversed()
                .thenComparing(player -> player.name).thenComparing(player -> player.id)).toList();
        List<Rank> ranks = new ArrayList<>();
        int lastScore = -1;
        int rank = 0;
        boolean reveal = room.state == State.REVEAL || room.state == State.FINISHED;
        for (LivePlayer player : players) {
            int score = totals.getOrDefault(player.id, 0);
            if (score != lastScore) rank = ranks.size() + 1;
            ranks.add(new Rank(player.accountId, player.name, rank, score, reveal ? current.getOrDefault(player.id, 0) : null));
            lastScore = score;
        }
        boolean active = room.state == State.ACTIVE;
        return new Room(room.id, room.hostId, room.code, content.title(), room.state, room.questionIndex,
                content.questions().size(), room.questionSeconds, active ? room.deadline : null, Instant.now(), room.revision,
                active ? content.questions().get(room.questionIndex).view(room.questionIndex) : null, ranks);
    }

    private List<LivePlayer> players(UUID id) {
        return data.createQuery("from LivePlayer p where p.roomId = :id", LivePlayer.class)
                .setParameter("id", id).getResultList();
    }

    private LivePlayer player(UUID room, UUID account) {
        return data.createQuery("from LivePlayer p where p.roomId = :room and p.accountId = :account", LivePlayer.class)
                .setParameter("room", room).setParameter("account", account).getResultStream().findFirst().orElse(null);
    }

    private QuizContent content(LiveRoom room) {
        return quizzes.byId(room.versionId).content();
    }

    private LiveRoom host(UUID actor, UUID id) {
        var room = find(id, LockModeType.PESSIMISTIC_WRITE);
        if (!room.hostId.equals(actor)) throw missing();
        return room;
    }

    private LiveRoom find(UUID id, LockModeType lock) {
        var room = data.find(LiveRoom.class, id, lock);
        if (room == null) throw missing();
        return room;
    }
}
