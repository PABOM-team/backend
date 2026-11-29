package com.pabom.backend.event.export.application;

import java.time.Duration;
import java.time.LocalDate;

final class MetricsPolicy {

    private MetricsPolicy() {}

    static Duration confirmedSetup(Duration observed, boolean repeatedStart) {
        // 반복 진입의 짝짓기 규칙이 정해지기 전에는 시작 이벤트가 유일한 경우만 계산한다.
        return repeatedStart ? null : observed;
    }

    static Integer reportWeek(ExportQuery query, LocalDate day) {
        // 실제 사용자별 테스트 시작일이 없어 요청 시작일 기준으로 완전히 포함된 두 주만 임시 표시한다.
        for (int week = 0; week < 2; week++) {
            LocalDate start = query.from().plusWeeks(week);
            LocalDate end = start.plusDays(6);
            if (!query.to().isBefore(end) && !day.isBefore(start) && !day.isAfter(end)) {
                return week;
            }
        }
        return null;
    }

    static boolean completeWeek(ExportQuery query, int week) {
        return !query.to().isBefore(query.from().plusWeeks(week).plusDays(6));
    }
}
