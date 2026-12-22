package com.questclusters.client;

import org.junit.jupiter.api.Test;

import static com.questclusters.client.AnimatedPictures.frameAt;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Which frame of a picture shows when. */
class AnimatedPicturesTest {
    private static final int[] DELAYS = {100, 300, 50};

    @Test
    void loopsByTheClock() {
        assertEquals(0, frameAt(DELAYS, 3, true, 0, 0));
        assertEquals(0, frameAt(DELAYS, 3, true, 0, 99));
        assertEquals(1, frameAt(DELAYS, 3, true, 0, 100));
        assertEquals(2, frameAt(DELAYS, 3, true, 0, 449));
        assertEquals(0, frameAt(DELAYS, 3, true, 0, 450));
        assertEquals(1, frameAt(DELAYS, 3, true, 0, 450L * 1_000_000 + 120));
    }

    @Test
    void stopsOnTheLastFrameAfterItsPlays() {
        assertEquals(0, frameAt(DELAYS, 3, true, 2, 460), "second time");
        assertEquals(2, frameAt(DELAYS, 3, true, 2, 900));
        assertEquals(2, frameAt(DELAYS, 3, true, 2, 1_000_000));
    }

    @Test
    void waitsForFramesNotDecodedYet() {
        assertEquals(0, frameAt(DELAYS, 1, false, 0, 5_000));
        assertEquals(1, frameAt(DELAYS, 2, false, 1, 5_000));
        assertEquals(0, frameAt(DELAYS, 2, true, 0, 400), "if the third is broken, the first two are played");
    }
}
