package com.pabom.backend.handover.domain;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HandoverCardTest {
    private static final Instant ISSUED_AT = Instant.parse("2026-12-08T09:00:00Z");

    @Test
    void expiresAtExactBoundaryWithoutWaitingForCleanup() {
        HandoverCard card = card();
        Instant expiry = ISSUED_AT.plus(Duration.ofDays(7));

        assertThat(card.getExpiresAt()).isEqualTo(expiry);
        assertThat(card.statusAt(expiry.minusNanos(1))).isEqualTo(HandoverStatus.ACTIVE);
        assertThat(card.statusAt(expiry)).isEqualTo(HandoverStatus.EXPIRED);
        assertThat(card.getStatus()).isEqualTo(HandoverStatus.ACTIVE);
    }

    @Test
    void closingClearsSnapshotAndPreventsAnotherTransition() {
        HandoverCard card = card();
        card.viewed(ISSUED_AT);
        card.close(HandoverStatus.REVOKED, ISSUED_AT.plusSeconds(10));

        assertThat(card.getActivePetId()).isNull();
        assertThat(card.getSnapshot()).isNull();
        assertThat(card.getViewCount()).isEqualTo(1);
        assertThat(card.getLastViewedAt()).isEqualTo(ISSUED_AT);
        assertThat(card.statusAt(ISSUED_AT.plus(Duration.ofDays(8)))).isEqualTo(HandoverStatus.REVOKED);
        assertThatThrownBy(() -> card.close(HandoverStatus.ACCEPTED, ISSUED_AT.plusSeconds(11)))
                .isInstanceOf(IllegalStateException.class);
    }

    private HandoverCard card() {
        return new HandoverCard("Xk7mPq2RtYzA", "code-hash", 1L, 2L, "request-id", "request-hash",
                "모찌", LocalDate.of(2026, 12, 8), true, 14, false, 0, false,
                1, 1, "{}", ISSUED_AT);
    }
}
