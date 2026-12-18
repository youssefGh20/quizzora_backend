package com.quizora.backend.assistance;

import static org.junit.jupiter.api.Assertions.*;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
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
    void generatesValidatedQuizNormalizesOpenRouterQuirksAndHandlesErrors() throws Exception {
        var capturedAuth = new AtomicReference<String>();
        var capturedTitle = new AtomicReference<String>();
        var capturedBody = new AtomicReference<String>();
        var nextStatus = new AtomicInteger(200);
        var nextBody = new AtomicReference<String>();

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat/completions", exchange -> {
            capturedAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            capturedTitle.set(exchange.getRequestHeaders().getFirst("X-Title"));
            capturedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = nextBody.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(nextStatus.get(), bytes.length);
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

            // 1. Standard fenced JSON response with extra unknown fields & MCQ validation
            nextStatus.set(200);
            nextBody.set(MAPPER.writeValueAsString(Map.of(
                    "choices", List.of(Map.of(
                            "finish_reason", "stop",
                            "message", Map.of("content", """
                                    ```json
                                    {
                                      "title": "La photosynthèse",
                                      "subject": "Biologie",
                                      "description": "Notions clés sur la photosynthèse.",
                                      "durationSeconds": 180,
                                      "extraField": "ignored",
                                      "questions": [
                                        {
                                          "prompt": "Quel pigment capte la lumière ?",
                                          "type": "mcq",
                                          "choices": [" Chlorophylle ", "Hémoglobine", "Mélanine"],
                                          "correct": [0],
                                          "points": 2,
                                          "explanation": "Ignoré proprement"
                                        },
                                        {
                                          "prompt": "Quel gaz est absorbé pendant la photosynthèse ?",
                                          "type": "MCQ",
                                          "choices": ["CO2", "N2"],
                                          "correct": [0]
                                        }
                                      ]
                                    }
                                    ```
                                    """)
                    ))
            )));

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
            assertEquals("Chlorophylle", quiz.questions().get(0).choices().get(0));
            assertEquals(1, quiz.questions().get(1).points());
            assertTrue(quiz.questions().stream().allMatch(q -> q.type() == QuizContent.Type.MCQ));

            // 2. OPEN question omitting choices/correct/points + array content parts -> succeeds cleanly
            nextStatus.set(200);
            nextBody.set(MAPPER.writeValueAsString(Map.of(
                    "choices", List.of(Map.of(
                            "finish_reason", "stop",
                            "message", Map.of("content", List.of(Map.of(
                                    "type", "text",
                                    "text", """
                                            {
                                              "title": "Histoire moderne",
                                              "subject": "Histoire",
                                              "description": "Questions ouvertes.",
                                              "questions": [
                                                {
                                                  "prompt": "Expliquez les causes de 1789.",
                                                  "type": "open"
                                                }
                                              ]
                                            }
                                            """
                            )))
                    ))
            )));

            QuizContent openQuiz = generation.generateQuiz(new QuestionGeneration.QuizRequest(
                    "Révolution française",
                    1,
                    QuestionGeneration.QuestionTypeMode.OPEN,
                    QuizContent.Difficulty.EASY,
                    "fr"
            ));
            assertEquals(1, openQuiz.questions().size());
            assertEquals(QuizContent.Type.OPEN, openQuiz.questions().get(0).type());
            assertTrue(openQuiz.questions().get(0).choices().isEmpty());
            assertTrue(openQuiz.questions().get(0).correct().isEmpty());
            assertEquals(1, openQuiz.questions().get(0).points());

            // 3. OpenRouter HTTP 200 containing embedded error object -> 502 BAD_GATEWAY
            nextStatus.set(200);
            nextBody.set(MAPPER.writeValueAsString(Map.of(
                    "error", Map.of(
                            "code", 429,
                            "type", "rate_limit_error",
                            "message", "Rate limit exceeded",
                            "metadata", Map.of("provider_name", "OpenAI")
                    )
            )));
            var embeddedError = assertThrows(ResponseStatusException.class, () -> generation.generateQuiz(
                    new QuestionGeneration.QuizRequest(
                            "La photosynthèse",
                            1,
                            QuestionGeneration.QuestionTypeMode.MCQ,
                            QuizContent.Difficulty.MEDIUM,
                            "fr"
                    )
            ));
            assertEquals(HttpStatus.BAD_GATEWAY, embeddedError.getStatusCode());

            // 4. OpenRouter non-2xx HTTP status (e.g. 402 / 429) -> 502 BAD_GATEWAY
            nextStatus.set(402);
            nextBody.set(MAPPER.writeValueAsString(Map.of(
                    "error", Map.of("code", 402, "message", "Insufficient credits")
            )));
            var httpError = assertThrows(ResponseStatusException.class, () -> generation.generateQuiz(
                    new QuestionGeneration.QuizRequest(
                            "La photosynthèse",
                            1,
                            QuestionGeneration.QuestionTypeMode.MCQ,
                            QuizContent.Difficulty.MEDIUM,
                            "fr"
                    )
            ));
            assertEquals(HttpStatus.BAD_GATEWAY, httpError.getStatusCode());

            // 5. Question type mismatch (OPEN returned when MCQ requested) -> 502 BAD_GATEWAY
            nextStatus.set(200);
            nextBody.set(MAPPER.writeValueAsString(Map.of(
                    "choices", List.of(Map.of(
                            "finish_reason", "stop",
                            "message", Map.of("content", """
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
                                    """)
                    ))
            )));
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

            // 6. Question count mismatch (expected 2, received 1) -> 502 BAD_GATEWAY
            var countMismatch = assertThrows(ResponseStatusException.class, () -> generation.generateQuiz(
                    new QuestionGeneration.QuizRequest(
                            "La photosynthèse",
                            2,
                            QuestionGeneration.QuestionTypeMode.OPEN,
                            QuizContent.Difficulty.HARD,
                            "fr"
                    )
            ));
            assertEquals(HttpStatus.BAD_GATEWAY, countMismatch.getStatusCode());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void handlesNetworkConnectionFailureGracefully() {
        // Connect to an unreachable local port to exercise ResourceAccessException logging
        var generation = new QuestionGeneration(
                new Snapshots(MAPPER),
                proposals(),
                "http://127.0.0.1:1/chat/completions",
                "or-test-key",
                "openai/gpt-4o-mini",
                "https://quizora.app",
                "Quizora"
        );
        var error = assertThrows(ResponseStatusException.class, () -> generation.generateQuiz(
                new QuestionGeneration.QuizRequest(
                        "Test réseau",
                        1,
                        QuestionGeneration.QuestionTypeMode.MCQ,
                        QuizContent.Difficulty.EASY,
                        "fr"
                )
        ));
        assertEquals(HttpStatus.BAD_GATEWAY, error.getStatusCode());
    }
}
