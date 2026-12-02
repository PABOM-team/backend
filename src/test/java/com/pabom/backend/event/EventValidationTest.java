package com.pabom.backend.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pabom.backend.event.application.service.EventRateLimiter;
import com.pabom.backend.event.domain.policy.EventValidationPolicy;
import com.pabom.backend.event.domain.type.EventType;
import com.pabom.backend.global.error.BusinessException;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EventValidationTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void keepsOnlyAllowedPropsAndDistinguishesZeroFromMissing() throws Exception {
        var props = EventValidationPolicy.sanitize(EventType.TODAY_VIEWED, mapper.readTree("""
                {"due_count":0,"done_count":-1,"view_date":"2026-02-30","report_count":5,
                 "nickname":"private","photo":{"url":"private"}}
                """));
        assertThat(props).isEqualTo(mapper.readTree("""
                {"due_count":0,"done_count":null,"overdue_count":null,"view_date":null}
                """));
        var valid = EventValidationPolicy.sanitize(EventType.TODAY_VIEWED, mapper.readTree("""
                {"due_count":1.5,"done_count":2147483648,"overdue_count":"4","view_date":"2028-02-29"}
                """));
        assertThat(valid).isEqualTo(mapper.readTree("""
                {"due_count":null,"done_count":null,"overdue_count":null,"view_date":"2028-02-29"}
                """));
        assertThat(EventValidationPolicy.sanitize(EventType.TODAY_VIEWED, null)).isEqualTo(mapper.readTree("""
                {"due_count":null,"done_count":null,"overdue_count":null,"view_date":null}
                """));
    }

    @Test
    void normalizesKnownEntriesAndDoesNotGuessAmbiguousLegacyEntries() {
        for (String entry : new String[]{"welcome", "pets_empty", "PETS_LIST", "handover"}) {
            var props = mapper.createObjectNode().put("entry", entry).put("memo", "private");
            assertThat(EventValidationPolicy.sanitize(EventType.PET_REGISTRATION_STARTED, props))
                    .isEqualTo(mapper.createObjectNode().put("entry", entry.toUpperCase(java.util.Locale.ROOT)));
        }
        for (String entry : new String[]{"pets", "today_empty", "https://pabom.app"}) {
            assertThat(EventValidationPolicy.sanitize(EventType.PET_REGISTRATION_STARTED,
                    mapper.createObjectNode().put("entry", entry)).path("entry").textValue())
                    .isEqualTo("UNKNOWN");
        }
    }

    @Test
    void identifiesClockSkewOnlyBeyondExactly24Hours() {
        Instant now = Instant.parse("2026-11-29T08:32:23Z");
        Instant past = now.minus(Duration.ofHours(24));
        Instant future = now.plus(Duration.ofHours(24));
        assertThat(EventValidationPolicy.hasClockSkew(past, now)).isFalse();
        assertThat(EventValidationPolicy.hasClockSkew(future, now)).isFalse();
        assertThat(EventValidationPolicy.hasClockSkew(past.minusNanos(1), now)).isTrue();
        assertThat(EventValidationPolicy.hasClockSkew(future.plusNanos(1), now)).isTrue();
    }

    @Test
    void rateLimitExpiresAtWindowBoundary() {
        var limiter = new EventRateLimiter(1, Duration.ofMinutes(1));
        UUID device = UUID.randomUUID();
        UUID session = UUID.randomUUID();
        Instant now = Instant.parse("2026-11-29T08:32:23Z");
        limiter.acquire(device, session, now);
        assertThatThrownBy(() -> limiter.acquire(device, session, now.plusSeconds(59)))
                .isInstanceOf(BusinessException.class);
        limiter.acquire(device, session, now.plusSeconds(60));
    }

}
