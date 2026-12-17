package com.example.sandinify.playlists.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlaylistOrderTest {

    @Test
    void createsReadableKeysAtTheEndsAndBetweenExistingRanks() {
        assertEquals("a", PlaylistOrder.between(null, null));
        assertEquals("b", PlaylistOrder.between("a", null));
        assertEquals("z", PlaylistOrder.between("y", null));
        assertEquals("za", PlaylistOrder.between("z", null));
        assertEquals("zb", PlaylistOrder.between("za", null));

        String between = PlaylistOrder.between("a", "b");
        assertEquals("az", between);
        assertTrue("a".compareTo(between) < 0);
        assertTrue(between.compareTo("b") < 0);
        assertTrue(PlaylistOrder.between("a", between).compareTo(between) < 0);
    }

    @Test
    void signalsExhaustedGapsSoTheServiceCanRebalance() {
        assertNull(PlaylistOrder.between("a", "aa"));
        assertNull(PlaylistOrder.between("z", "za"));

        String first = PlaylistOrder.at(0, 3);
        String middle = PlaylistOrder.at(1, 3);
        String last = PlaylistOrder.at(2, 3);
        assertTrue(first.compareTo(middle) < 0);
        assertTrue(middle.compareTo(last) < 0);
        assertNotEquals(first, middle);
        assertTrue(PlaylistOrder.between(first, middle) != null);
        assertTrue(PlaylistOrder.temporaryAt(0, 2).startsWith("~"));
    }
}
