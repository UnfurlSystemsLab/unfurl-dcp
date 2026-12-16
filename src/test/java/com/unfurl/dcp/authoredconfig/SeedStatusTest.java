package com.unfurl.dcp.authoredconfig;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests the A.16 seed status codec: every standard state round-trips in the wire form without nulls; and the reader
 * refuses anything outside the shape (a state it does not know, an unknown field, a malformed or misplaced digest, a
 * body over 4 KiB, not JSON) as {@code CONFIGURATION_SEED_STATUS_INVALID}.
 */
class SeedStatusTest {
    private static final String A = "a".repeat(64);
    private static final String B = "b".repeat(64);

    @Test
    void roundTripsEveryState() {
        for (SeedStatus status : new SeedStatus[] {
                new SeedStatus(SeedStatus.State.NONE, null, null),
                new SeedStatus(SeedStatus.State.NONE, null, B),
                new SeedStatus(SeedStatus.State.NONE, A, null),
                new SeedStatus(SeedStatus.State.APPLIED, A, A),
                new SeedStatus(SeedStatus.State.ALREADY_APPLIED, A, A),
                new SeedStatus(SeedStatus.State.NOT_APPLIED_STORE_NOT_EMPTY, A, B),
                new SeedStatus(SeedStatus.State.NOT_APPLIED_STORE_NOT_EMPTY, A, null)}) {
            assertThat(SeedStatus.parse(status.encode())).isEqualTo(status);
        }
        assertThat(new String(new SeedStatus(SeedStatus.State.NONE, null, null).encode(), StandardCharsets.UTF_8))
                .isEqualTo("{\"state\":\"NONE\"}");
        assertThat(new String(new SeedStatus(SeedStatus.State.APPLIED, A, A).encode(), StandardCharsets.UTF_8))
                .isEqualTo("{\"state\":\"APPLIED\",\"bundle_digest\":\"" + A + "\",\"recorded_digest\":\"" + A + "\"}");
    }

    @Test
    void refusesAnythingOutsideTheShape() {
        for (String body : new String[] {
                "{\"state\":\"MERGED\",\"bundle_digest\":\"" + A + "\"}",
                "{\"state\":\"APPLIED\",\"bundle_digest\":\"" + A + "\",\"detail\":\"x\"}",
                "{\"state\":\"APPLIED\",\"bundle_digest\":\"ABC\"}",
                "{\"state\":\"APPLIED\"}",
                "{\"state\":\"APPLIED\",\"bundle_digest\":\"" + A + "\",\"bundle_digest\":\"" + B + "\"}",
                "[\"APPLIED\"]",
                "not json",
                "{\"state\":\"NONE\",\"recorded_digest\":\"" + "c".repeat(5000) + "\"}"}) {
            assertThatThrownBy(() -> SeedStatus.parse(body.getBytes(StandardCharsets.UTF_8))).as(body)
                    .isInstanceOfSatisfying(AuthoredConfigurationException.class, refused ->
                            assertThat(refused.code()).isEqualTo(AuthoredConfigurationException.Code.CONFIGURATION_SEED_STATUS_INVALID));
        }
        assertThatThrownBy(() -> SeedStatus.parse(new byte[0])).isInstanceOf(AuthoredConfigurationException.class);
    }
}
