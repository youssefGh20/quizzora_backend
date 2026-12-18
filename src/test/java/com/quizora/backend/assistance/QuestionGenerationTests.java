package com.quizora.backend.assistance;

import static org.junit.jupiter.api.Assertions.*;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import com.quizora.backend.common.Snapshots;
import com.quizora.backend.quiz.QuizContent;
import com.sun.net.httpserver.HttpServer;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

class QuestionGenerationTests {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static Proposals proposals() {
        var validator = Validation.buildDefaultValidatorFactory().getValidator();
        return new Proposals(null, null, validator);
    }

    @Test
    void extractsJsonFromCodeFencesAndRawStrings() {
        String fenced = "```json\n{\"title\": \"Test\"}\n```";
        assertEquals("{\"title\": \"Test\"}", QuestionGeneration.extractJsonObject(fenced));
        assertEquals("{\"ok\": true}", QuestionGeneration.extractJsonObject("Voici: {\"ok\": true} !"));
    }

    @Test
    void returnsServiceUnavailableWhenApiKeyMissing() {
        var generation = new QuestionGeneration(
                new Snapshots(MAPPER),
                proposals(),
                "https://openrouter.ai/api/v1/chat/completions",
                "",
                "openai/gpt-4o-mini",
                "https://quizora.app",
                "Quizora"
        );
        assertFalse(generation.enabled());
        var error = assertThrows(ResponseStatusException.class, () -> generation.generateQuiz(
                new QuestionGeneration.QuizRequest(
                        "Photosynthèse",
                        3,
                        QuestionGeneration.QuestionTypeMode.MCQ,
                        QuizContent.Difficulty.MEDIUM,
                        "fr"
                )
        ));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, error.getStatusCode());
    }

    @Test
    void generatesValidatedQuizViaOpenRouterAndEnforcesQuestionType() throws Exception {
        var capturedAuth = new AtomicReference<String>();
        var capturedTitle = new AtomicReference<String>();
        var capturedBody = new AtomicReference<String>();
        var nextContent = new AtomicReference<String>();

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat/completions", exchange -> {
            capturedAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            capturedTitle.set(exchange.getRequestHeaders().getFirst("X-Title"));
            capturedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String reply = MAPPER.writeValueAsString(Map.of(
                    "choices", List.of(Map.of("message", Map.of("content", nextContent.get())))
            ));
            byte[] bytes = reply.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/chat/completions";
            var generation = new QuestionGeneration(
                    new Snapshots(MAPPER),
                    proposals(),
                    url,
                    "or-test-key",
                    "openai/gpt-4o-mini",
                    "https://quizora.app",
                    "Quizora"
            );
            assertTrue(generation.enabled());

            nextContent.set("""
                    ```json
                    {
                      "title": "La photosynthèse",
                      "subject": "Biologie",
                      "description": "Notions clés sur la photosynthèse.",
                      "durationSeconds": 180,
                      "questions": [
                        {
                          "prompt": "Quel pigment capte la lumière ?",
                          "type": "MCQ",
                          "choices": ["Chlorophylle", "Hémoglobine", "Mélanine"],
                          "correct": [0],
                          "points": 2
                        },
                        {
                          "prompt": "Quel gaz est absorbé pendant la photosynthèse ?",
                          "type": "MCQ",
                          "choices": ["CO2", "N2"],
                          "correct": [0],
                          "points": 1
                        }
                      ]
                    }
                    ```
                    """);

            QuizContent quiz = generation.generateQuiz(new QuestionGeneration.QuizRequest(
                    "La photosynthèse au lycée",
                    2,
                    QuestionGeneration.QuestionTypeMode.MCQ,
                    QuizContent.Difficulty.MEDIUM,
                    "fr"
            ));

            assertEquals("Bearer or-test-key", capturedAuth.get());
            assertEquals("Quizora", capturedTitle.get());
            assertTrue(capturedBody.get().contains("\"model\":\"openai/gpt-4o-mini\""));
            assertEquals("La photosynthèse", quiz.title());
            assertEquals("Biologie", quiz.subject());
            assertEquals(180, quiz.durationSeconds());
            assertEquals(2, quiz.questions().size());
            assertTrue(quiz.questions().stream().allMatch(q -> q.type() == QuizContent.Type.MCQ));

            // Now return an OPEN question when MCQ was requested -> must reject with 502
            nextContent.set("""
                    {
                      "title": "Mauvais type",
                      "subject": "Biologie",
                      "description": "",
                      "durationSeconds": 120,
                      "questions": [
                        {
                          "prompt": "Expliquez le cycle de Calvin.",
                          "type": "OPEN",
                          "choices": [],
                          "correct": [],
                          "points": 2
                        }
                      ]
                    }
                    """);

            var mismatch = assertThrows(ResponseStatusException.class, () -> generation.generateQuiz(
                    new QuestionGeneration.QuizRequest(
                            "La photosynthèse",
                            1,
                            QuestionGeneration.QuestionTypeMode.MCQ,
                            QuizContent.Difficulty.HARD,
                            "fr"
                    )
            ));
            assertEquals(HttpStatus.BAD_GATEWAY, mismatch.getStatusCode());
        } finally {
            server.stop(0);
        }
    }
}
