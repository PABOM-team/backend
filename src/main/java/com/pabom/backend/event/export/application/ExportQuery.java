package com.pabom.backend.event.export.application;

import com.pabom.backend.auth.domain.error.AuthErrorCode;
import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.user.domain.type.AccountType;
import java.time.LocalDate;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;

public record ExportQuery(Type type, LocalDate from, LocalDate to, String cohort, boolean includeExcluded,
                          AccountType accountType) {

    public static final ZoneId KST = ZoneId.of("Asia/Seoul");

    public static ExportQuery parse(String type, String from, String to, String cohort, String includeExcluded,
                                    String accountType) {
        Type exportType = switch (type) {
            case "events" -> Type.EVENTS;
            case "metrics" -> Type.METRICS;
            default -> throw new BusinessException(ExportErrorCode.EXPORT_TYPE_INVALID);
        };
        LocalDate start = date(from);
        LocalDate end = date(to);
        if (start.isAfter(end) || ChronoUnit.DAYS.between(start, end) >= 62) {
            throw new BusinessException(ExportErrorCode.DATE_RANGE_INVALID);
        }
        boolean include = switch (includeExcluded == null ? "false" : includeExcluded) {
            case "true" -> true;
            case "false" -> false;
            default -> throw invalid();
        };
        if (cohort != null && (cohort.isBlank() || cohort.length() > 100)) {
            throw invalid();
        }
        try {
            return new ExportQuery(exportType, start, end, cohort, include,
                    accountType == null ? null : AccountType.valueOf(accountType));
        } catch (IllegalArgumentException exception) {
            throw invalid();
        }
    }

    private static LocalDate date(String value) {
        if (value == null || !value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
            throw invalid();
        }
        try {
            LocalDate parsed = LocalDate.parse(value);
            if (parsed.getYear() < 1) {
                throw invalid();
            }
            return parsed;
        } catch (DateTimeParseException exception) {
            throw invalid();
        }
    }

    private static BusinessException invalid() {
        return new BusinessException(AuthErrorCode.VALIDATION_FAILED);
    }

    public Instant start() {
        return from.atStartOfDay(KST).toInstant();
    }

    public Instant end() {
        return to.plusDays(1).atStartOfDay(KST).toInstant();
    }

    public enum Type {
        EVENTS, METRICS
    }
}
