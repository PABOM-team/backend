package com.pabom.backend.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pabom.backend.event.application.service.EventRateLimiter;
import com.pabom.backend.event.domain.policy.EventValidationPolicy;
import com.pabom.backend.event.domain.type.EventType;
import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.record.domain.entity.CareItem;
import com.pabom.backend.record.infrastructure.persistence.CareItemJpaRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EventValidationTest {

    private final CareItemJpaRepository items = mock(CareItemJpaRepository.class);
    private final EventValidationPolicy policy = new EventValidationPolicy(items);
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void validatesAllowedKeysAndTypesWithoutRequiringProps() throws Exception {
        CareItem item = mock(CareItem.class);
        when(item.getCode()).thenReturn("FEED");
        when(items.findByCode("FEED")).thenReturn(Optional.of(item));

        assertProps(EventType.TASK_CHECK_OPENED, "{\"item_code\":\"FEED\",\"routine_id\":42}", true);
        assertProps(EventType.TASK_CHECK_OPENED, "{\"item_code\":\"unknown\"}", false);
        assertProps(EventType.TODAY_VIEWED, "{\"due_count\":-1}", false);
        assertProps(EventType.TODAY_VIEWED, "{\"due_count\":1.5}", false);
        assertProps(EventType.TODAY_VIEWED, "{\"date\":\"2026-11-29\"}", false);
        assertProps(EventType.TODAY_VIEWED, "{\"memo\":\"abc\"}", false);
        assertProps(EventType.TODAY_VIEWED, "[]", false);
        assertProps(EventType.HANDOVER_CARD_VIEWED, "{\"logged_in\":true}", true);
        assertProps(EventType.HANDOVER_CARD_VIEWED, "{\"logged_in\":1}", false);
        assertProps(EventType.PET_REGISTRATION_STARTED, "{\"entry\":\"today_empty\"}", true);
        assertProps(EventType.PET_REGISTRATION_STARTED, "{\"entry\":\"https://pabom.app\"}", false);
        assertProps(EventType.REPORT_PREP_VIEWED, "{\"days_left\":-3}", true);
        assertProps(EventType.HISTORY_VIEWED, "{\"filter_pet\":1}", false);
        assertProps(EventType.LEGAL_GUIDE_VIEWED, "{\"entry\":\"pets\"}", false);
        assertProps(EventType.PAGE_VIEWED, "{\"referrer_screen\":\"SCR-H01\"}", true);
        assertProps(EventType.PAGE_VIEWED, "{\"screen_id\":\"SCR-" + "A".repeat(97) + "\"}", false);
        assertProps(EventType.TODAY_VIEWED, "{}", true);
    }

    @Test
    void acceptsExactTimeBoundaries() {
        Instant now = Instant.parse("2026-11-29T08:32:23Z");
        Instant oldest = now.minus(Duration.ofDays(7));
        Instant newest = now.plus(Duration.ofMinutes(5));
        assertThat(policy.acceptsTime(oldest, now)).isTrue();
        assertThat(policy.acceptsTime(newest, now)).isTrue();
        assertThat(policy.acceptsTime(oldest.minusNanos(1), now)).isFalse();
        assertThat(policy.acceptsTime(newest.plusNanos(1), now)).isFalse();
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

    private void assertProps(EventType type, String props, boolean valid) throws Exception {
        assertThat(policy.acceptsProps(type, mapper.readTree(props))).isEqualTo(valid);
    }
}
