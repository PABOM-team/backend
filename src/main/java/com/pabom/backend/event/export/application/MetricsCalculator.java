package com.pabom.backend.event.export.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pabom.backend.event.domain.type.EventSource;
import com.pabom.backend.event.domain.type.EventType;
import com.pabom.backend.event.export.infrastructure.ExportRepository.MetricEvent;
import com.pabom.backend.user.domain.type.AccountType;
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
    private final LocalDate today;
    private final boolean evaluation;
    private final Set<LocalDate> weekOne = new HashSet<>();
    private final Set<LocalDate> weekTwo = new HashSet<>();
    private Instant registration;
    private boolean setupExcluded;
    private Duration setupDuration;
    private long historyViews;

    MetricsCalculator(ExportQuery query, ObjectMapper mapper, MetricEvent first, LocalDate today) {
        this.query = query;
        this.mapper = mapper;
        this.first = first;
        this.today = today;
        this.evaluation = AccountType.EVAL.name().equals(first.accountType());
    }

    long userId() {
        return first.userId();
    }

    void accept(MetricEvent event) {
        if (EventSource.CLIENT.name().equals(event.source())) {
            acceptClient(event);
        } else if (evaluation && EventSource.SERVER.name().equals(event.source())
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
        if (EventType.HISTORY_VIEWED.code().equals(event.code())) {
            historyViews++;
            return;
        }
        // 첫 사용 경험을 측정하므로 확정된 결과는 이후 추가 등록이나 오늘 화면 조회로 바꾸지 않는다.
        if (setupDuration != null || setupExcluded) {
            return;
        }
        if (EventType.PET_REGISTRATION_STARTED.code().equals(event.code())) {
            // 완료 전 재진입은 연속된 첫 사용 흐름으로 볼 수 없다. 기간 전 시작 이력도 추가 등록을 최초로 세지 않게 한다.
            if (registration != null || event.registrationBeforePeriod()) {
                setupExcluded = true;
            } else {
                registration = event.occurredAt();
            }
        } else if (EventType.TODAY_VIEWED.code().equals(event.code()) && registration != null
                && hasDueTask(event.todayProps())) {
            setupDuration = Duration.between(registration, event.occurredAt());
        }
    }

    private boolean hasDueTask(String props) {
        if (props == null) {
            return false;
        }
        try {
            var due = mapper.readTree(props).path("due_count");
            return due.isIntegralNumber() && due.canConvertToInt() && due.intValue() > 0;
        } catch (JsonProcessingException exception) {
            return false;
        }
    }

    Result result() {
        Duration duration = setupDuration;
        BigDecimal seconds = duration == null ? null : BigDecimal.valueOf(duration.getSeconds())
                .add(BigDecimal.valueOf(duration.getNano(), 9));
        BigDecimal ratio = first.samples() == 0 ? null : BigDecimal.valueOf(first.withinLimit())
                .divide(BigDecimal.valueOf(first.samples()), 6, RoundingMode.HALF_UP);
        Integer daysOne = evaluation && MetricsPolicy.completeWeek(query, 0, today) ? weekOne.size() : null;
        Integer daysTwo = evaluation && MetricsPolicy.completeWeek(query, 1, today) ? weekTwo.size() : null;
        Boolean meets = daysOne == null || daysTwo == null ? null : daysOne >= 3 && daysTwo >= 3;
        return new Result(first.cohort(), first.accountType(), plain(seconds), duration == null ? null
                : duration.compareTo(Duration.ofSeconds(180)) <= 0, plain(first.medianMs()), first.samples(),
                plain(ratio), daysOne, daysTwo, meets, historyViews);
    }

    private String plain(BigDecimal value) {
        return value == null ? null : value.stripTrailingZeros().toPlainString();
    }

    record Result(String cohort, String accountType, String m01Seconds, Boolean within180s, String medianMs, long count,
                  String within10sRatio, Integer weekOne, Integer weekTwo, Boolean meets3Days, long historyViews) {}
}
