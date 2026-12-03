package com.xhlcli.context;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ContextCompactionPolicyTest {
    @Test
    void validatesWatermarksAndObservationBounds() {
        assertEquals(new ContextCompactionPolicy(0.80, 0.50, 5, 600, 24000), ContextCompactionPolicy.defaults());
        assertDoesNotThrow(() -> new ContextCompactionPolicy(1, 1, 1, 0, 1024));
        assertThrows(IllegalArgumentException.class, () -> new ContextCompactionPolicy(Double.NaN, .5, 1, 0, 1024));
        assertThrows(IllegalArgumentException.class, () -> new ContextCompactionPolicy(.8, .9, 1, 0, 1024));
        assertThrows(IllegalArgumentException.class, () -> new ContextCompactionPolicy(.8, 0, 1, 0, 1024));
        assertThrows(IllegalArgumentException.class, () -> new ContextCompactionPolicy(.8, .5, 0, 0, 1024));
        assertThrows(IllegalArgumentException.class, () -> new ContextCompactionPolicy(.8, .5, 1, -1, 1024));
        assertThrows(IllegalArgumentException.class, () -> new ContextCompactionPolicy(.8, .5, 1, 0, 1023));
    }
}
