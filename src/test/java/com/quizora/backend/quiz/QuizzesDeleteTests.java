package com.quizora.backend.quiz;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import com.quizora.backend.common.Snapshots;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class QuizzesDeleteTests {

    @Test
    void ownerDeletesPublishedQuizAfterClearingPublishedReference() {
        EntityManager entityManager = mock(EntityManager.class);
        Snapshots snapshots = mock(Snapshots.class);
        Quizzes service = new Quizzes(entityManager, snapshots);

        UUID ownerId = UUID.randomUUID();
        Quiz quiz = new Quiz(ownerId, "{}");
        quiz.publishedId = UUID.randomUUID();

        when(entityManager.find(Quiz.class, quiz.id, LockModeType.PESSIMISTIC_WRITE)).thenReturn(quiz);

        service.delete(ownerId, quiz.id);

        assertNull(quiz.publishedId);
        InOrder order = inOrder(entityManager);
        order.verify(entityManager).find(Quiz.class, quiz.id, LockModeType.PESSIMISTIC_WRITE);
        order.verify(entityManager).flush();
        order.verify(entityManager).remove(quiz);
    }

    @Test
    void nonOwnerCannotDeleteAnotherUsersQuiz() {
        EntityManager entityManager = mock(EntityManager.class);
        Snapshots snapshots = mock(Snapshots.class);
        Quizzes service = new Quizzes(entityManager, snapshots);

        UUID ownerId = UUID.randomUUID();
        UUID outsiderId = UUID.randomUUID();
        Quiz quiz = new Quiz(ownerId, "{}");

        when(entityManager.find(Quiz.class, quiz.id, LockModeType.PESSIMISTIC_WRITE)).thenReturn(quiz);

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.delete(outsiderId, quiz.id));
        assertEquals(HttpStatus.NOT_FOUND, error.getStatusCode());
        verify(entityManager, never()).remove(any());
    }

    @Test
    void deleteCascadeMigrationCoversAllQuizDependentTables() throws Exception {
        try (var stream = getClass().getResourceAsStream("/db/migration/V3__quiz_delete_cascade.sql")) {
            assertNotNull(stream, "V3__quiz_delete_cascade.sql must exist on the classpath");
            String sql = new String(stream.readAllBytes(), StandardCharsets.UTF_8).toLowerCase();

            assertTrue(sql.contains("deferrable initially deferred"));
            assertTrue(sql.contains("quiz_versions_quiz_id_fkey"));
            assertTrue(sql.contains("assignments_version_id_fkey"));
            assertTrue(sql.contains("attempts_quiz_id_fkey"));
            assertTrue(sql.contains("attempts_version_id_fkey"));
            assertTrue(sql.contains("attempts_assignment_id_fkey"));
            assertTrue(sql.contains("attempts_quiz_id_version_id_fkey"));
            assertTrue(sql.contains("attempts_assignment_id_version_id_fkey"));
            assertTrue(sql.contains("live_rooms_version_id_fkey"));
            assertTrue(sql.contains("live_players_room_id_fkey"));
            assertTrue(sql.contains("live_answers_room_id_fkey"));
            assertTrue(sql.contains("live_answers_player_id_fkey"));
            assertTrue(sql.contains("live_answers_room_id_player_id_fkey"));
            assertTrue(sql.contains("question_proposals_quiz_id_fkey"));
        }
    }
}
