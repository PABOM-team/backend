package com.pabom.backend.event.export.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pabom.backend.event.export.infrastructure.ExportRepository;
import com.pabom.backend.event.export.infrastructure.ExportRepository.MetricEvent;
import com.pabom.backend.event.export.presentation.CsvWriter;
import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.user.domain.repository.UserRepository;
import com.pabom.backend.user.domain.type.UserRole;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.function.Consumer;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Slf4j
public class ExportService {

    public static final String EVENTS_HEADER = "event_uid,event_name,source,user_key,device_id,session_id,screen_id,"
            + "props_json,occurred_at_kst,received_at_kst,account_type,cohort,platform,clock_skew";
    public static final String METRICS_HEADER = "user_key,cohort,m01_seconds,m01_within_180s,m02_median_ms,m02_count,"
            + "m02_within_10s_ratio,m03_active_days_w1,m03_active_days_w2,m03_meets_3days,history_viewed_count,account_type";

    private final UserRepository users;
    private final ExportRepository repository;
    private final ObjectMapper mapper;
    private final Clock clock;

    @Transactional(readOnly = true)
    public void requireAdmin(long userId) {
        users.findById(userId).filter(user -> !user.isWithdrawn() && user.getRole() == UserRole.ADMIN)
                .orElseThrow(() -> new BusinessException(ExportErrorCode.FORBIDDEN));
    }

    @Transactional(readOnly = true)
    public void write(long adminId, ExportQuery query, Function<Long, String> userKey, CsvWriter csv) {
        log.info("Admin CSV export. adminId={} type={} from={} to={} includeExcluded={}",
                adminId, query.type(), query.from(), query.to(), query.includeExcluded());
        if (query.type() == ExportQuery.Type.EVENTS) {
            csv.header(EVENTS_HEADER);
            repository.events(query, event -> csv.row(event.uid(), event.name(), event.source(),
                    userKey.apply(event.userId()), event.deviceId(), event.sessionId(), event.screenId(),
                    event.props() == null ? "null" : event.props(), kst(event.occurredAt()), kst(event.receivedAt()),
                    event.accountType(), event.cohort(), event.platform(), event.clockSkew()));
        } else {
            csv.header(METRICS_HEADER);
            var rows = new MetricRows(query, userKey, csv, LocalDate.now(clock.withZone(ExportQuery.KST)));
            repository.metrics(query, rows);
            rows.flush();
        }
    }

    private String kst(Instant value) {
        return DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(value.atZone(ExportQuery.KST));
    }

    private final class MetricRows implements Consumer<MetricEvent> {

        private final ExportQuery query;
        private final Function<Long, String> userKey;
        private final CsvWriter csv;
        private final LocalDate today;
        private MetricsCalculator current;

        private MetricRows(ExportQuery query, Function<Long, String> userKey, CsvWriter csv, LocalDate today) {
            this.query = query;
            this.userKey = userKey;
            this.csv = csv;
            this.today = today;
        }

        @Override
        public void accept(MetricEvent event) {
            // 사용자 단위 정렬 결과를 받아 완료된 한 행을 즉시 내보낸다.
            if (current == null || current.userId() != event.userId()) {
                flush();
                current = new MetricsCalculator(query, mapper, event, today);
            }
            current.accept(event);
        }

        private void flush() {
            if (current != null) {
                var result = current.result();
                csv.row(userKey.apply(current.userId()), result.cohort(), result.m01Seconds(), result.within180s(),
                        result.medianMs(), result.count(), result.within10sRatio(), result.weekOne(), result.weekTwo(),
                        result.meets3Days(), result.historyViews(), result.accountType());
            }
        }
    }
}
