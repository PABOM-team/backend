package com.pabom.backend.event.export.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pabom.backend.event.domain.type.EventSource;
import com.pabom.backend.event.domain.type.EventType;
import com.pabom.backend.event.export.infrastructure.ExportRepository.MetricEvent;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;

final class MetricsCalculator {

    private final ExportQuery query;
    private final ObjectMapper mapper;
    private final MetricEvent first;
    private final Set<LocalDate> weekOne = new HashSet<>();
    private final Set<LocalDate> weekTwo = new HashSet<>();
    private Instant registration;
    private boolean ambiguousRegistration;
    private Duration setupDuration;
    private long historyViews;

    MetricsCalculator(ExportQuery query, ObjectMapper mapper, MetricEvent first) {
        this.query = query;
        this.mapper = mapper;
        this.first = first;
    }

    long userId() {
        return first.userId();
    }

    void accept(MetricEvent event) {
        if (EventSource.CLIENT.name().equals(event.source())) {
            acceptClient(event);
        } else if (EventSource.SERVER.name().equals(event.source())
                && (EventType.TASK_COMPLETED.code().equals(event.code())
                        || EventType.RECORD_CREATED_MANUAL.code().equals(event.code()))) {
            LocalDate day = event.occurredAt().atZone(ExportQuery.KST).toLocalDate();
            Integer week = MetricsPolicy.reportWeek(query, day);
            if (week != null) {
                (week == 0 ? weekOne : weekTwo).add(day);
            }
        }
    }

    private void acceptClient(MetricEvent event) {
        if (EventType.PET_REGISTRATION_STARTED.code().equals(event.code())) {
            ambiguousRegistration |= registration != null;
            registration = event.occurredAt();
        } else if (EventType.TODAY_VIEWED.code().equals(event.code()) && registration != null
                && setupDuration == null && hasDueTask(event.todayProps())) {
            setupDuration = Duration.between(registration, event.occurredAt());
        } else if (EventType.HISTORY_VIEWED.code().equals(event.code())) {
            historyViews++;
        }
    }

    private boolean hasDueTask(String props) {
        if (props == null) {
            return false;
        }
        try {
            var due = mapper.readTree(props).path("due_count");
            return due.isIntegralNumber() && due.bigIntegerValue().signum() > 0;
        } catch (JsonProcessingException exception) {
            return false;
        }
    }

    Result result() {
        Duration duration = MetricsPolicy.confirmedSetup(setupDuration, ambiguousRegistration);
        BigDecimal seconds = duration == null ? null : BigDecimal.valueOf(duration.getSeconds())
                .add(BigDecimal.valueOf(duration.getNano(), 9));
        BigDecimal ratio = first.samples() == 0 ? null : BigDecimal.valueOf(first.withinLimit())
                .divide(BigDecimal.valueOf(first.samples()), 6, RoundingMode.HALF_UP);
        // 달성 기준이 미확정이라 주차별 관찰값과 별개로 달성 여부는 빈 값으로 내보낸다.
        return new Result(first.cohort(), plain(seconds), duration == null ? null
                : duration.compareTo(Duration.ofSeconds(180)) <= 0, plain(first.medianMs()), first.samples(),
                plain(ratio), MetricsPolicy.completeWeek(query, 0) ? weekOne.size() : null,
                MetricsPolicy.completeWeek(query, 1) ? weekTwo.size() : null, historyViews);
    }

    private String plain(BigDecimal value) {
        return value == null ? null : value.stripTrailingZeros().toPlainString();
    }

    record Result(String cohort, String m01Seconds, Boolean within180s, String medianMs, long count,
                  String within10sRatio, Integer weekOne, Integer weekTwo, long historyViews) {}
}
