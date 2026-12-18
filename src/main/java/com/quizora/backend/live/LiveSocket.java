package com.quizora.backend.live;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.quizora.backend.common.Snapshots;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.socket.*;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;

@Component
public class LiveSocket extends TextWebSocketHandler {
    private static final Logger log = LoggerFactory.getLogger(LiveSocket.class);
    private record Subscribe(UUID roomId, String token) {}
    private record Output(String type, LiveRooms.Room room) {}
    private record Connection(WebSocketSession socket, Instant opened, UUID room, Instant expires) {}

    private final Map<String, Connection> connections = new ConcurrentHashMap<>();
    private final LiveRooms rooms;
    private final JwtDecoder decoder;
    private final Snapshots json;

    public LiveSocket(LiveRooms rooms, JwtDecoder decoder, Snapshots json) {
        this.rooms = rooms;
        this.decoder = decoder;
        this.json = json;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws IOException {
        if (connections.size() >= 500) {
            session.close(CloseStatus.SERVICE_OVERLOAD);
            return;
        }
        session.setTextMessageSizeLimit(8192);
        var socket = new ConcurrentWebSocketSessionDecorator(session, 3000, 128 * 1024);
        connections.put(session.getId(), new Connection(socket, Instant.now(), null, null));
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws IOException {
        Connection connection = connections.get(session.getId());
        if (connection == null) return;
        if (connection.room != null) return;
        try {
            Subscribe input = json.read(message.getPayload(), Subscribe.class);
            Jwt jwt = decoder.decode(input.token);
            UUID actor = UUID.fromString(jwt.getSubject());
            rooms.read(actor, input.roomId);
            var subscribed = new Connection(connection.socket, connection.opened, input.roomId, jwt.getExpiresAt());
            if (connections.replace(session.getId(), connection, subscribed)) {
                send(subscribed, json.write(new Output("room", rooms.read(actor, input.roomId))));
            }
        } catch (RuntimeException exception) {
            session.close(CloseStatus.POLICY_VIOLATION);
        }
    }

    @TransactionalEventListener
    public void broadcast(LiveRooms.Changed event) {
        String message = json.write(new Output("room", event.room()));
        connections.values().forEach(connection -> {
            if (event.room().id().equals(connection.room) && Instant.now().isBefore(connection.expires)) send(connection, message);
        });
    }

    @Scheduled(fixedDelay = 20000)
    public void heartbeat() {
        Instant now = Instant.now();
        connections.values().forEach(connection -> {
            if (connection.room == null && connection.opened.plusSeconds(10).isBefore(now)
                    || connection.expires != null && !now.isBefore(connection.expires)) {
                close(connection);
            } else if (connection.room != null) {
                send(connection, "{\"type\":\"heartbeat\"}");
            }
        });
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        connections.remove(session.getId());
    }

    private void send(Connection connection, String message) {
        try {
            connection.socket.sendMessage(new TextMessage(message));
        } catch (IOException | RuntimeException exception) {
            log.debug("WebSocket delivery failed for room {} ({})", connection.room,
                    exception.getClass().getSimpleName());
            close(connection);
        }
    }

    private void close(Connection connection) {
        connections.remove(connection.socket.getId(), connection);
        try {
            connection.socket.close();
        } catch (IOException ignored) {
            // The peer may already have closed the transport.
        }
    }
}
