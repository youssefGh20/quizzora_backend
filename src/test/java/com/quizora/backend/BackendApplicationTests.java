package com.quizora.backend;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.net.http.*;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.function.Predicate;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@EnabledIfEnvironmentVariable(named = "QUIZORA_INTEGRATION", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class BackendApplicationTests {
    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate database;
    final HttpClient client = HttpClient.newHttpClient();

    record Session(String token, String email) {}

    @Test
    void teacherCannotBeSelfAssignedAndOldTokenLosesGroupAccess() throws Exception {
        String email = UUID.randomUUID() + "@quizora.test";
        var payload = Map.of("email", email, "name", "Othmane Alami",
                "password", "test-only-password", "role", "TEACHER");
        call("POST", "/auth/register", null, payload, 403);
        call("POST", "/auth/login", null, Map.of("email", email, "password", "test-only-password"), 401);
        var creator = register("CREATOR");
        call("POST", "/groups", creator, Map.of("name", "Classe"), 403);
        var teacher = register("TEACHER");
        call("GET", "/groups", teacher, null, 200);
        assertEquals(1, database.update("update accounts set role = 'CREATOR' where email = ?", teacher.email()));
        call("GET", "/groups", teacher, null, 403);
    }

    @Test
    void versionedPrivateQuizManualCorrectionAndScopedExport() throws Exception {
        Session teacher = register("TEACHER");
        Session learner = register("PARTICIPANT");
        Session outsider = register("TEACHER");
        call("PUT", "/profile", learner, Map.of("name", "=Participant"), 200);
        call("POST", "/quizzes", learner, quiz("Privé", "PRIVATE", false), 403);
        var draft = call("POST", "/quizzes", teacher, quiz("Version initiale", "PRIVATE", true), 201);
        var id = draft.path("id").asText();
        var code = draft.path("shareCode").asText();
        call("POST", "/quizzes/" + id + "/publication", teacher, null, 200);
        var shared = call("GET", "/library/share/" + code, null, null, 200);
        assertEquals("Version initiale", shared.path("title").asText());
        assertFalse(shared.has("questions"));
        call("POST", "/quizzes/" + id + "/attempts", learner, Map.of(), 404);

        var group = call("POST", "/groups", teacher, Map.of("name", "Classe A"), 200).path("id").asText();
        call("POST", "/groups/" + group + "/members", teacher, Map.of("email", learner.email), 200);
        call("POST", "/groups/" + group + "/assignments", teacher, Map.of("quizId", id), 200);
        var assignment = call("GET", "/assignments", learner, null, 200).get(0).path("id").asText();
        var attempt = call("POST", "/quizzes/" + id + "/attempts", learner, Map.of("assignmentId", assignment), 200);
        var resultId = attempt.path("result").path("id").asText();
        assertFalse(attempt.path("questions").get(0).has("correct"));
        assertEquals(resultId, call("POST", "/quizzes/" + id + "/attempts", learner,
                Map.of("assignmentId", assignment), 200).path("result").path("id").asText());

        call("PUT", "/quizzes/" + id, teacher, quiz("Version suivante", "PUBLIC", false), 200);
        call("POST", "/quizzes/" + id + "/publication", teacher, null, 200);
        var library = call("GET", "/library?q=version&subject=Sciences&difficulty=EASY&popular=true", null, null, 200);
        assertTrue(java.util.stream.StreamSupport.stream(library.spliterator(), false)
                .anyMatch(row -> id.equals(row.path("id").asText())));

        call("PUT", "/attempts/" + resultId + "/answers/0", learner, Map.of("choices", List.of(0, 2)), 200);
        call("PUT", "/attempts/" + resultId + "/answers/1", learner, Map.of("choices", List.of(), "text", "Explication"), 200);
        var submitted = call("POST", "/attempts/" + resultId + "/submit", learner, null, 200).path("result");
        assertEquals("PENDING_REVIEW", submitted.path("status").asText());
        assertEquals("Version initiale", submitted.path("title").asText());
        assertEquals(2, submitted.path("score").asInt());
        call("POST", "/quizzes/" + id + "/attempts", learner, Map.of("assignmentId", assignment), 409);
        call("GET", "/reviews/" + resultId, outsider, null, 404);
        call("GET", "/groups/" + group + "/results.csv", outsider, null, 404);

        var finalResult = call("PUT", "/reviews/" + resultId + "/1", teacher,
                Map.of("points", 3, "feedback", "Très bien"), 200).path("result");
        assertEquals("COMPLETED", finalResult.path("status").asText());
        assertEquals(5, finalResult.path("score").asInt());
        assertEquals(5, call("GET", "/attempts", learner, null, 200).get(0).path("score").asInt());
        var csv = send("GET", "/groups/" + group + "/results.csv", teacher, null);
        assertEquals(200, csv.statusCode());
        assertTrue(csv.body().contains("'=Participant"));
        assertTrue(csv.body().contains("Version initiale"));
    }

    @Test
    void livePublishesClockAndLeaderboardOverWebSocket() throws Exception {
        Session host = register("CREATOR");
        Session learner = register("PARTICIPANT");
        Session outsider = register("CREATOR");
        var id = call("POST", "/quizzes", host, quiz("Direct", "PUBLIC", false), 201).path("id").asText();
        call("POST", "/quizzes/" + id + "/publication", host, null, 200);
        var room = call("POST", "/live", host, Map.of("quizId", id, "questionSeconds", 5), 201);
        var roomId = room.path("id").asText();
        var roomPath = "/live/" + roomId;
        call("GET", roomPath, outsider, null, 404);
        call("POST", "/live/join", learner, Map.of("code", room.path("code").asText()), 200);
        call("POST", roomPath + "/next", outsider, null, 404);

        var messages = new LinkedBlockingQueue<JsonNode>();
        WebSocket socket = socket((payload, received) -> messages.add(payload));
        try {
            socket.sendText(json.writeValueAsString(Map.of("roomId", roomId, "token", learner.token)), true).join();
            await(messages, node -> "LOBBY".equals(node.path("state").asText()));
            call("POST", roomPath + "/next", host, null, 200);
            var active = await(messages, node -> "ACTIVE".equals(node.path("state").asText()));
            assertTrue(active.path("deadline").isString());
            assertFalse(active.path("question").has("correct"));
            var answer = Map.of("questionIndex", 0, "choices", List.of(0, 2));
            call("POST", roomPath + "/answers", learner, answer, 204);
            call("POST", roomPath + "/answers", learner, answer, 409);
            var reveal = await(messages, node -> "REVEAL".equals(node.path("state").asText()));
            assertTrue(reveal.path("leaderboard").get(0).path("score").asInt() >= 500);
            call("POST", roomPath + "/answers", learner, answer, 409);
            call("POST", roomPath + "/next", host, null, 200);
            await(messages, node -> "FINISHED".equals(node.path("state").asText()));
            assertEquals("FINISHED", call("GET", roomPath, learner, null, 200).path("state").asText());
        } finally {
            socket.abort();
        }
    }


    @Test
    void excelRequiresReviewBeforeDraftChange() throws Exception {
        Session author = register("CREATOR");
        Session other = register("CREATOR");
        var draft = call("POST", "/quizzes", author, quiz("Import et génération", "PUBLIC", false), 201);
        String id = draft.path("id").asText();
        String code = draft.path("shareCode").asText();
        call("POST", "/quizzes/" + id + "/publication", author, null, 200);

        var template = client.send(HttpRequest.newBuilder(URI.create(apiUrl("/assistance/excel/template")))
                .header("Authorization", "Bearer " + author.token).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, template.statusCode());
        byte[] workbook;
        try (var excel = new XSSFWorkbook(new ByteArrayInputStream(template.body()));
             var output = new ByteArrayOutputStream()) {
            var sheet = excel.getSheetAt(0);
            var row = sheet.createRow(1);
            row.createCell(0).setCellValue("Quel choix est correct ?");
            row.createCell(1).setCellValue("Un");
            row.createCell(2).setCellValue("Deux");
            row.createCell(9).setCellValue("7");
            excel.write(output);
            var rejected = upload("/assistance/excel/preview", author, "questions.xlsx", output.toByteArray(), Map.of());
            assertTrue(rejected.path("proposalId").isNull());
            assertEquals(2, rejected.path("errors").get(0).path("row").asInt());
            row.getCell(9).setCellValue("1,2");
            output.reset();
            excel.write(output);
            workbook = output.toByteArray();
        }
        var preview = upload("/assistance/excel/preview", author, "questions.xlsx", workbook, Map.of());
        var approval = Map.of("quizId", id, "questions", preview.path("questions"));
        String approve = "/assistance/proposals/" + preview.path("proposalId").asText() + "/approve";
        call("POST", approve, other, approval, 404);
        var withExcel = call("POST", approve, author, approval, 200);
        assertEquals(2, withExcel.path("content").path("questions").size());
        call("POST", approve, author, approval, 409);
        assertEquals(1, call("GET", "/library/share/" + code, null, null, 200).path("questionCount").asInt());

    }

    @Test
    @EnabledIfEnvironmentVariable(named = "QUIZORA_AI_LIVE_TEST", matches = "true")
    void realProviderGeneratesThemeAndPdfProposals() throws Exception {
        Session author = register("CREATOR");
        assertTrue(call("GET", "/assistance", author, null, 200).path("aiEnabled").asBoolean());
        var draft = call("POST", "/quizzes", author, quiz("Recette IA", "PUBLIC", false), 201);
        String id = draft.path("id").asText();
        String code = draft.path("shareCode").asText();
        call("POST", "/quizzes/" + id + "/publication", author, null, 200);

        var ai = call("POST", "/assistance/ai/theme", author, Map.of("theme", "Suites", "count", 1,
                "difficulty", "MEDIUM", "language", "fr"), 200);
        assertEquals("AI_THEME", ai.path("source").asText());
        assertEquals("Suites", ai.path("reference").asText());
        assertEquals(1, ai.path("questions").size());
        assertEquals(1, call("GET", "/quizzes", author, null, 200).get(0).path("content").path("questions").size());
        var withAi = call("POST", "/assistance/proposals/" + ai.path("proposalId").asText() + "/approve", author,
                Map.of("quizId", id, "questions", ai.path("questions")), 200);
        assertEquals(2, withAi.path("content").path("questions").size());

        try (var document = new PDDocument(); var output = new ByteArrayOutputStream()) {
            var page = new PDPage();
            document.addPage(page);
            try (var text = new PDPageContentStream(document, page)) {
                text.beginText();
                text.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                text.newLineAtOffset(32, 680);
                text.showText("Le triangle a exactement trois sommets et trois angles.");
                text.endText();
            }
            document.save(output);
            var pdf = upload("/assistance/ai/pdf", author, "geometrie.pdf", output.toByteArray(),
                    Map.of("count", "1", "difficulty", "EASY", "language", "fr"));
            assertEquals("AI_PDF", pdf.path("source").asText());
            assertEquals("geometrie.pdf", pdf.path("reference").asText());
            assertEquals(1, pdf.path("questions").size());
        }
        assertEquals(1, call("GET", "/library/share/" + code, null, null, 200).path("questionCount").asInt());
    }

    private JsonNode upload(String path, Session actor, String filename, byte[] bytes,
                            Map<String, String> fields) throws Exception {
        String boundary = "quizora-" + UUID.randomUUID();
        var body = new ByteArrayOutputStream();
        for (var field : fields.entrySet()) {
            body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + field.getKey()
                    + "\"\r\n\r\n" + field.getValue() + "\r\n").getBytes(StandardCharsets.UTF_8));
        }
        body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\""
                + filename + "\"\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(bytes);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        var response = client.send(HttpRequest.newBuilder(URI.create(apiUrl(path)))
                .header("Authorization", "Bearer " + actor.token)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode(), response::body);
        return json.readTree(response.body());
    }

    private String apiUrl(String path) {
        return "http://127.0.0.1:" + port + "/api" + path;
    }


    @Test
    @EnabledIfEnvironmentVariable(named = "QUIZORA_LOAD_TEST", matches = "true")
    void revealsLeaderboardToThirtyPlayersWithinTarget() throws Exception {
        Session host = register("CREATOR");
        var quizId = call("POST", "/quizzes", host, quiz("Recette à trente", "PRIVATE", false), 201).path("id").asText();
        call("POST", "/quizzes/" + quizId + "/publication", host, null, 200);
        var room = call("POST", "/live", host, Map.of("quizId", quizId, "questionSeconds", 8), 201);
        String roomId = room.path("id").asText();
        String path = "/live/" + roomId;
        var sessions = new ArrayList<Session>();
        var sockets = new ArrayList<WebSocket>();
        var delays = new LinkedBlockingQueue<Instant>();
        try {
            for (int i = 0; i < 30; i++) {
                Session learner = register("PARTICIPANT");
                sessions.add(learner);
                call("POST", "/live/join", learner, Map.of("code", room.path("code").asText()), 200);
            }
            for (Session learner : sessions) {
                var subscribed = new CompletableFuture<Void>();
                WebSocket socket = socket((payload, arrival) -> {
                    String state = payload.path("room").path("state").asText();
                    if ("LOBBY".equals(state)) subscribed.complete(null);
                    if ("REVEAL".equals(state)) delays.add(arrival);
                });
                sockets.add(socket);
                socket.sendText(json.writeValueAsString(Map.of("roomId", roomId, "token", learner.token)), true).join();
                subscribed.get(15, TimeUnit.SECONDS);
            }
            Instant deadline = Instant.parse(call("POST", path + "/next", host, null, 200).path("deadline").asText());
            try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
                var answers = sessions.stream().map(learner -> pool.submit(() -> {
                    call("POST", path + "/answers", learner, Map.of("questionIndex", 0, "choices", List.of(0, 2)), 204);
                    return null;
                })).toList();
                for (var answer : answers) answer.get(10, TimeUnit.SECONDS);
            }
            var milliseconds = new ArrayList<Long>();
            for (int i = 0; i < 30; i++) {
                long remaining = Math.max(1, Duration.between(Instant.now(), deadline.plusSeconds(6)).toMillis());
                Instant received = delays.poll(remaining, TimeUnit.MILLISECONDS);
                if (received == null) {
                    var server = call("GET", path, host, null, 200);
                    fail("Classement reçu par " + milliseconds.size() + "/30 joueurs. État serveur : "
                            + server.path("state").asText() + ", révision : " + server.path("revision").asLong()
                            + ", attente après échéance : " + Duration.between(deadline, Instant.now()).toMillis() + " ms");
                }
                milliseconds.add(Duration.between(deadline, received).toMillis());
            }
            milliseconds.sort(Long::compare);
            long p95 = milliseconds.get(28);
            System.out.println("Quizora TA-12 : classement reçu par 30 clients, p95 = " + p95 + " ms.");
            assertTrue(p95 <= 2000, "Le p95 du classement doit être inférieur ou égal à deux secondes");
        } finally {
            sockets.forEach(WebSocket::abort);
        }
    }

    @Test
    void ownerCanDeleteQuizWithCascadingDependenciesAndOutsiderCannot() throws Exception {
        Session teacher = register("TEACHER");
        Session outsider = register("CREATOR");
        Session learner = register("PARTICIPANT");

        var draft = call("POST", "/quizzes", teacher, quiz("Quiz à supprimer", "PUBLIC", false), 201);
        var id = draft.path("id").asText();
        call("POST", "/quizzes/" + id + "/publication", teacher, null, 200);

        var group = call("POST", "/groups", teacher, Map.of("name", "Classe Delete"), 200).path("id").asText();
        call("POST", "/groups/" + group + "/members", teacher, Map.of("email", learner.email), 200);
        call("POST", "/groups/" + group + "/assignments", teacher, Map.of("quizId", id), 200);
        var assignment = call("GET", "/assignments", learner, null, 200).get(0).path("id").asText();
        call("POST", "/quizzes/" + id + "/attempts", learner, Map.of("assignmentId", assignment), 200);
        call("POST", "/live", teacher, Map.of("quizId", id, "questionSeconds", 15), 201);

        call("DELETE", "/quizzes/" + id, learner, null, 403);
        call("DELETE", "/quizzes/" + id, outsider, null, 404);
        call("DELETE", "/quizzes/" + id, teacher, null, 204);

        var owned = call("GET", "/quizzes", teacher, null, 200);
        assertFalse(java.util.stream.StreamSupport.stream(owned.spliterator(), false)
                .anyMatch(row -> id.equals(row.path("id").asText())));
        call("DELETE", "/quizzes/" + id, teacher, null, 404);
    }

    private WebSocket socket(java.util.function.BiConsumer<JsonNode, Instant> consumer) throws Exception {
        return client.newWebSocketBuilder().buildAsync(URI.create("ws://127.0.0.1:" + port + "/ws/live"),
                new WebSocket.Listener() {
                    final StringBuilder fragments = new StringBuilder();

                    @Override
                    public CompletionStage<?> onText(WebSocket ws, CharSequence text, boolean last) {
                        fragments.append(text);
                        if (last) {
                            consumer.accept(json.readTree(fragments.toString()), Instant.now());
                            fragments.setLength(0);
                        }
                        ws.request(1);
                        return null;
                    }
                }).get(6, TimeUnit.SECONDS);
    }

    private JsonNode await(BlockingQueue<JsonNode> messages, Predicate<JsonNode> predicate) throws InterruptedException {
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
        while (System.nanoTime() < limit) {
            var event = messages.poll(250, TimeUnit.MILLISECONDS);
            if (event != null && predicate.test(event.path("room"))) return event.path("room");
        }
        throw new AssertionError("Transition WebSocket attendue non reçue");
    }

    private Session register(String role) throws Exception {
        String email = UUID.randomUUID() + "@quizora.test";
        String publicRole = "TEACHER".equals(role) ? "CREATOR" : role;
        var response = call("POST", "/auth/register", null,
                Map.of("email", email, "name", role, "password", "test-only-password", "role", publicRole), 201);
        if ("TEACHER".equals(role)) {
            assertEquals(1, database.update("update accounts set role = 'TEACHER' where email = ?", email));
            response = call("POST", "/auth/login", null, Map.of("email", email, "password", "test-only-password"), 200);
        }
        assertEquals(role, response.path("profile").path("role").asText());
        return new Session(response.path("token").asText(), email);
    }

    private Map<String, Object> quiz(String title, String visibility, boolean includeOpen) {
        var mcq = Map.of("prompt", "Quels nombres sont pairs ?", "type", "MCQ",
                "choices", List.of("2", "3", "4"), "correct", List.of(0, 2), "points", 2);
        var open = Map.of("prompt", "Expliquez votre réponse.", "type", "OPEN",
                "choices", List.of(), "correct", List.of(), "points", 3);
        return Map.of("title", title, "subject", "Sciences", "description", "Exercice",
                "difficulty", "EASY", "visibility", visibility, "durationSeconds", 60, "maxAttempts", 1,
                "questions", includeOpen ? List.of(mcq, open) : List.of(mcq));
    }

    private JsonNode call(String method, String path, Session actor, Object body, int expected) throws Exception {
        var response = send(method, path, actor, body);
        assertEquals(expected, response.statusCode(), () -> method + " " + path + " -> " + response.body());
        return response.body().isEmpty() ? null : json.readTree(response.body());
    }

    private HttpResponse<String> send(String method, String path, Session actor, Object body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(apiUrl(path)))
                .timeout(Duration.ofSeconds(path.startsWith("/assistance/ai/") ? 65 : 10)).header("Content-Type", "application/json");
        if (actor != null) request.header("Authorization", "Bearer " + actor.token);
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
