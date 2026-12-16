package com.pabom.backend.event.export.application;

import java.time.LocalDate;

final class MetricsPolicy {

    private MetricsPolicy() {}

    static Integer reportWeek(ExportQuery query, LocalDate day) {
        // 평가 주차는 달력 요일과 독립적으로 운영자가 정한 조회 시작일에 맞춘다.
        for (int week = 0; week < 2; week++) {
            LocalDate start = query.from().plusWeeks(week);
            LocalDate end = start.plusDays(6);
            if (!query.to().isBefore(end) && !day.isBefore(start) && !day.isAfter(end)) {
                return week;
            }
        }
        return null;
    }

    static boolean completeWeek(ExportQuery query, int week, LocalDate today) {
        LocalDate lastDay = query.from().plusWeeks(week).plusDays(6);
        // 미래 종료일을 조회해도 마지막 날이 실제로 지나기 전에는 달성 여부를 확정하지 않는다.
        return !query.to().isBefore(lastDay) && today.isAfter(lastDay);
    }
}
