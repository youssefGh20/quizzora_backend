package com.quizora.backend.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;

class ScoringTests {
    @Test
    void rewardsAccuracyAndSpeed() {
        assertEquals(1000, LiveRooms.score(true, 0, 5000));
        assertEquals(750, LiveRooms.score(true, 2500, 5000));
        assertEquals(500, LiveRooms.score(true, 5000, 5000));
        assertEquals(0, LiveRooms.score(false, 0, 5000));
    }
}
