package com.pulseops.rca.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class LogFingerprintsTest {

    @Test
    void sameShapeSameFingerprint() {
        String a = LogFingerprints.of("Order 4711 failed after 32 ms for user 9b2f1c3e-1d2a-4f00-8a7b-0c1d2e3f4a5b");
        String b = LogFingerprints.of("Order 4712 failed after 40 ms for user 0f2f1c3e-1d2a-4f00-8a7b-0c1d2e3f4a5c");
        assertThat(a).isEqualTo(b);
        assertThat(a).isEqualTo("order <n> failed after <n> ms for user <id>");
    }

    @Test
    void quotedValuesAndLongHexAreHidden() {
        assertThat(LogFingerprints.of("Key 'abc' not found in 0x7f3a9b2c4d5e6f70"))
                .isEqualTo("key <value> not found in <id>");
        assertThat(LogFingerprints.of("first line\n\tat com.example.Stack")).isEqualTo("first line");
        assertThat(LogFingerprints.of(null)).isEqualTo("");
    }

    @Test
    void hugeCraftedLinesNeitherCrashNorSlowDown() {
        String dotted = "v" + "1.".repeat(8_000) + "1";
        String timed = "x " + "1:2,".repeat(5_000);
        assertThat(LogFingerprints.of(dotted).length() <= LogFingerprints.MAX_LENGTH).isEqualTo(true);
        assertThat(LogFingerprints.of(timed).length() <= LogFingerprints.MAX_LENGTH).isEqualTo(true);
    }
}
