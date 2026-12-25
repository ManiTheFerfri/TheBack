package com.theback;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TheBackPluginRngModeTest {

    @Test
    void allowsParallelDeterministicAndRejectsSourceReplayOnLiveStartup() {
        assertDoesNotThrow(() -> TheBackPlugin.validateRuntimeRngMode("parallel-deterministic"));

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> TheBackPlugin.validateRuntimeRngMode("source-replay")
        );
        assertTrue(ex.getMessage().contains("ParitySnapshotTest"), ex.getMessage());
        assertTrue(ex.getMessage().contains("parallel-deterministic"), ex.getMessage());
    }
}
