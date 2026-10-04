package com.candor.common;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class IdsAndHashingTest {

    @Test
    void idsAreVersion7AndTimeOrdered() throws InterruptedException {
        UUID first = Ids.newId();
        Thread.sleep(2);
        UUID second = Ids.newId();

        assertThat(first.version()).isEqualTo(7);
        assertThat(first.variant()).isEqualTo(2);
        assertThat(second.toString()).as("later ids sort after earlier ones").isGreaterThan(first.toString());
    }

    @Test
    void idsAreUnique() {
        Set<UUID> ids = new HashSet<>();
        for (int i = 0; i < 10_000; i++) {
            ids.add(Ids.newId());
        }
        assertThat(ids).hasSize(10_000);
    }

    @Test
    void sha256IsHexAndStable() {
        assertThat(Hashing.sha256Hex("abc"))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    @Test
    void legacyHashMatchesTheOriginalJavaScriptImplementation() {
        // Reference values computed with the original JobTrail's lib/text.js hash().
        assertThat(Hashing.legacyDjb2Base36("abc")).isEqualTo("3772q3");
        assertThat(Hashing.legacyDjb2Base36("Experiență profesională")).isEqualTo("1rn1r2g");
        assertThat(Hashing.legacyDjb2Base36("")).isEqualTo("45h");
    }
}
