package com.pabom.backend.careguideline.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RoutineDueDateCalculatorTest {
    private final RoutineDueDateCalculator calculator = new RoutineDueDateCalculator();

    @ParameterizedTest
    @CsvSource({
            "1, 2026-12-04, 2026-12-04, 2026-12-05",
            "3, 2026-12-09, 2026-12-07, 2026-12-10",
            "7, 2026-12-14, 2026-12-08, 2026-12-15",
            "14, 2026-12-28, 2026-12-15, 2026-12-29",
            "30, 2027-01-01, 2026-12-31, 2027-01-30",
            "30, 2027-05-10, 2027-04-30, 2027-05-30",
            "7, 2026-11-30, 2026-12-01, 2026-12-01"
    })
    void calculatesCurrentAndNextOccurrenceFromTheSameBase(
            int interval, LocalDate date, LocalDate current, LocalDate next) {
        LocalDate base = LocalDate.of(2026, 12, 1);
        LocalDate effective = calculator.effectiveDueDate(base, interval, date);
        assertThat(effective).isEqualTo(current);
        assertThat(calculator.nextUpcomingDate(effective, interval, date)).isEqualTo(next);
    }

    @Test
    void keepsUnscheduledAndInvalidIntervalsFromProducingRecurrences() {
        LocalDate base = LocalDate.of(2026, 12, 1);
        LocalDate date = base.plusDays(7);
        assertThat(calculator.effectiveDueDate(null, 7, date)).isNull();
        assertThat(calculator.effectiveDueDate(base, null, date)).isEqualTo(base);
        assertThat(calculator.effectiveDueDate(base, 0, date)).isEqualTo(base);
        assertThat(calculator.effectiveDueDate(base, -1, date)).isEqualTo(base);
        assertThat(calculator.nextUpcomingDate(base, 0, date)).isNull();
        assertThat(calculator.nextUpcomingDate(base, null, base.minusDays(1))).isEqualTo(base);
    }

    @Test
    void calculatesRegistrationDateItemsInAsiaSeoul() {
        Instant registeredAt = Instant.parse("2026-11-01T15:30:00Z");
        Instant expected = Instant.parse("2026-11-02T03:00:00Z");

        for (String code : new String[] {"FEED", "WATER", "MIST", "HUMID_HIDE", "WEIGHT"}) {
            assertThat(calculator.firstDueAt(code, true, 3, registeredAt)).as(code).isEqualTo(expected);
        }
    }

    @Test
    void calculatesRegistrationDatePlusIntervalItems() {
        Instant registeredAt = Instant.parse("2026-11-01T15:30:00Z");
        Map<String, Integer> intervals = Map.of("CLEAN", 30, "SHED_CHECK", 7, "MULTIVITAMIN", 14);

        assertThat(intervals).allSatisfy((code, interval) ->
                assertThat(calculator.firstDueAt(code, true, interval, registeredAt)).as(code)
                        .isEqualTo(LocalDate.of(2026, 11, 2).plusDays(interval)
                                .atTime(12, 0).atZone(RoutineDueDateCalculator.SERVICE_ZONE).toInstant()));
    }

    @Test
    void keepsDefaultDisabledItemsUnscheduledUntilEnabled() {
        Instant registeredAt = Instant.parse("2026-11-01T15:30:00Z");

        assertThat(calculator.firstDueAt("FEED_INSECT", false, 7, registeredAt)).isNull();
        assertThat(calculator.firstDueAt("UVB_LAMP", false, 180, registeredAt)).isNull();
        assertThat(calculator.firstDueAfterEnable("FEED_INSECT", 7, registeredAt))
                .isEqualTo(Instant.parse("2026-11-09T03:00:00Z"));
        assertThat(calculator.firstDueAfterEnable("UVB_LAMP", 180, registeredAt))
                .isEqualTo(Instant.parse("2027-05-01T03:00:00Z"));
    }

    @Test
    void calculatesNextDateFromActualCompletionDateForFutureCompletionApi() {
        assertThat(calculator.nextDueAfterCompletion(LocalDate.of(2026, 11, 4), 3))
                .isEqualTo(Instant.parse("2026-11-07T03:00:00Z"));
    }

    @Test
    void doesNotInventScheduleForUnknownItemCode() {
        Instant anchor = Instant.parse("2026-11-01T15:30:00Z");
        assertThat(calculator.firstDueAt("FUTURE_ITEM", true, 5, anchor)).isNull();
        assertThat(calculator.firstDueAfterEnable("FUTURE_ITEM", 5, anchor)).isNull();
    }
}
