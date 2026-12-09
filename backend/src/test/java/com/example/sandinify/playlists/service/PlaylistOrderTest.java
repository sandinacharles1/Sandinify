package com.example.sandinify.playlists.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlaylistOrderTest {

    @Test
    void createsKeysBetweenExistingRanksAndRebalancesInOrder() {
        String first = PlaylistOrder.between(null, null);
        String second = PlaylistOrder.between(first, null);
        String beforeFirst = PlaylistOrder.between(null, first);
        String between = PlaylistOrder.between(first, second);

        assertTrue(beforeFirst.compareTo(first) < 0);
        assertTrue(first.compareTo(between) < 0);
        assertTrue(between.compareTo(second) < 0);
        assertNotEquals(first, second);
        assertTrue(first.matches("[a-z]{38}"));
        assertTrue(PlaylistOrder.at(0, 3).compareTo(PlaylistOrder.at(1, 3)) < 0);
        assertTrue(PlaylistOrder.temporaryAt(0, 2).matches("Z[a-z]{37}"));
    }

    @Test
    void signalsWhenAKeyGapHasBeenExhausted() {
        String lower = PlaylistOrder.between(null, null);
        String upper = PlaylistOrder.between(lower, null);

        String next;
        do {
            next = PlaylistOrder.between(lower, upper);
            if (next != null) {
                upper = next;
            }
        } while (next != null);

        assertTrue(PlaylistOrder.between(lower, upper) == null);
    }
}
