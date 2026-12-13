package com.pabom.backend.careguideline.application.service;

import com.pabom.backend.record.domain.entity.Routine;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class RoutineDueDateCalculator {
    static final ZoneId SERVICE_ZONE = ZoneId.of("Asia/Seoul");
    static final LocalTime DATE_ONLY_TIME = LocalTime.NOON;

    private static final Set<String> DUE_ON_START_DATE = Set.of(
            "FEED", "WATER", "MIST", "HUMID_HIDE", "WEIGHT");
    private static final Set<String> DUE_AFTER_INTERVAL = Set.of(
            "CLEAN", "SHED_CHECK", "MULTIVITAMIN");
    private static final Set<String> DUE_AFTER_ENABLE_INTERVAL = Set.of(
            "FEED_INSECT", "UVB_LAMP");

    public Instant firstDueAt(String careItemCode, boolean active, int intervalDays, Instant registeredAt) {
        if (!active) return null;

        LocalDate registrationDate = toServiceDate(registeredAt);
        if (DUE_ON_START_DATE.contains(careItemCode)) {
            return toDateOnlyInstant(registrationDate);
        }
        if (DUE_AFTER_INTERVAL.contains(careItemCode)) {
            return toDateOnlyInstant(registrationDate.plusDays(intervalDays));
        }
        return null;
    }

    public Instant firstDueAfterEnable(String careItemCode, int intervalDays, Instant enabledAt) {
        if (!DUE_AFTER_ENABLE_INTERVAL.contains(careItemCode)) return null;
        return toDateOnlyInstant(toServiceDate(enabledAt).plusDays(intervalDays));
    }

    public Instant firstDueForHandover(String itemCode, boolean active, Integer intervalDays, Instant acceptedAt) {
        if (!active || intervalDays == null) return null;
        if (itemCode != null) {
            Instant scheduled = firstDueAt(itemCode, true, intervalDays, acceptedAt);
            if (scheduled != null) return scheduled;
            scheduled = firstDueAfterEnable(itemCode, intervalDays, acceptedAt);
            if (scheduled != null) return scheduled;
        }
        return toDateOnlyInstant(toServiceDate(acceptedAt));
    }

    public Instant nextDueAfterCompletion(LocalDate actualCompletionDate, int intervalDays) {
        return toDateOnlyInstant(actualCompletionDate.plusDays(intervalDays));
    }

    Instant scheduleBaseAt(Routine routine, Instant latestOccurredAt) {
        Instant stored = routine.getNextDueAt();
        // 미루기 지정일은 완료, 건너뛰기, 취소 등으로 미루기가 해제될 때까지 기준일로 사용한다.
        if (stored != null && routine.getPostponedBaseDue() != null) return stored;
        if (latestOccurredAt == null) {
            LocalDate start = routine.getStartDate();
            return stored != null || start == null ? stored : toDateOnlyInstant(start);
        }
        LocalDate handledOn = toServiceDate(latestOccurredAt);
        if (validInterval(routine.getIntervalDays()) && (stored == null || !toServiceDate(stored).isAfter(handledOn))) {
            return nextDueAfterCompletion(handledOn, routine.getIntervalDays());
        }
        return stored;
    }

    public LocalDate effectiveDueDate(LocalDate base, Integer intervalDays, LocalDate date) {
        if (base == null || !validInterval(intervalDays) || date.isBefore(base)) return base;
        long elapsedDays = ChronoUnit.DAYS.between(base, date);
        return base.plusDays(elapsedDays / intervalDays * intervalDays);
    }

    LocalDate nextUpcomingDate(LocalDate effectiveDueDate, Integer intervalDays, LocalDate date) {
        if (effectiveDueDate == null || effectiveDueDate.isAfter(date)) return effectiveDueDate;
        if (!validInterval(intervalDays)
                || ChronoUnit.DAYS.between(effectiveDueDate, LocalDate.MAX) < intervalDays) return null;
        return effectiveDueDate.plusDays(intervalDays);
    }

    Instant effectiveDueAt(Routine routine, Instant latestOccurredAt, LocalDate date) {
        if (!routine.isActive() || routine.getIntervalDays() == null) return routine.getNextDueAt();
        Instant base = scheduleBaseAt(routine, latestOccurredAt);
        if (base == null) return null;
        LocalDate baseDate = toServiceDate(base);
        LocalDate effective = effectiveDueDate(baseDate, routine.getIntervalDays(), date);
        return effective.equals(baseDate) ? base : toDateOnlyInstant(effective);
    }

    private boolean validInterval(Integer intervalDays) {
        return intervalDays != null && intervalDays > 0;
    }

    public LocalDate toServiceDate(Instant instant) {
        return instant.atZone(SERVICE_ZONE).toLocalDate();
    }

    public Instant toDateOnlyInstant(LocalDate date) {
        return date.atTime(DATE_ONLY_TIME).atZone(SERVICE_ZONE).toInstant();
    }
}
