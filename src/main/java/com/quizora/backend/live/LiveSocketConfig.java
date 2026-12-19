package com.quizora.backend.live;

import java.util.Arrays;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.socket.config.annotation.*;

@Configuration
@EnableWebSocket
@EnableScheduling
public class LiveSocketConfig implements WebSocketConfigurer {
    private final LiveSocket socket;
    private final String[] origins;

    public LiveSocketConfig(LiveSocket socket, @Value("${quizora.origins}") String origins) {
        this.socket = socket;
        this.origins = Arrays.stream(origins.split(",")).map(String::strip).toArray(String[]::new);
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(socket, "/ws/live").setAllowedOriginPatterns(origins);
    }
}
