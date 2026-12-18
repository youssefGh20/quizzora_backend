package com.quizora.backend.live;

import static com.quizora.backend.account.SecurityConfig.*;
import java.util.List;
import java.util.UUID;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/live")
public class LiveController {
    private final LiveRooms rooms;

    public LiveController(LiveRooms rooms) {
        this.rooms = rooms;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    LiveRooms.Room create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody LiveRooms.Create input) {
        return rooms.create(author(jwt), input);
    }

    @PostMapping("/join")
    LiveRooms.Room join(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody LiveRooms.Join input) {
        return rooms.join(user(jwt), input);
    }

    @GetMapping
    List<LiveRooms.RoomSummary> history(@AuthenticationPrincipal Jwt jwt) {
        return rooms.history(user(jwt));
    }

    @GetMapping("/{id}")
    LiveRooms.Room read(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return rooms.read(user(jwt), id);
    }

    @PostMapping("/{id}/next")
    LiveRooms.Room next(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return rooms.next(author(jwt), id);
    }

    @PostMapping("/{id}/cancel")
    LiveRooms.Room cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return rooms.cancel(author(jwt), id);
    }

    @PostMapping("/{id}/answers")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void answer(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @Valid @RequestBody LiveRooms.Answer input) {
        rooms.answer(user(jwt), id, input);
    }
}
