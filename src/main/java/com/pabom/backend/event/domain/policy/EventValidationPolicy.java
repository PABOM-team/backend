package com.pabom.backend.event.domain.policy;

import com.fasterxml.jackson.databind.JsonNode;
import com.pabom.backend.event.domain.type.EventType;
import com.pabom.backend.record.infrastructure.persistence.CareItemJpaRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class EventValidationPolicy {

    private static final Pattern SCREEN = Pattern.compile("SCR-[A-Za-z0-9][A-Za-z0-9_-]{0,95}");
    private static final Set<String> PET_ENTRIES = Set.of("welcome", "pets", "handover", "today_empty");

    private final CareItemJpaRepository careItems;

    public static boolean isScreen(String value) {
        return SCREEN.matcher(value).matches();
    }

    public boolean acceptsProps(EventType type, JsonNode props) {
        if (props == null || props.isNull()) {
            return true;
        }
        if (!props.isObject()) {
            return false;
        }
        // 이벤트별 키와 값의 허용 목록을 적용해 자유 입력이나 미확정 속성이 저장되지 않게 한다.
        for (var field : props.properties()) {
            var kind = type.clientProps().get(field.getKey());
            if (kind == null || !acceptsValue(kind, field.getValue())) {
                return false;
            }
        }
        return true;
    }

    private boolean acceptsValue(EventType.PropKind kind, JsonNode value) {
        return switch (kind) {
            case SCREEN -> value.isTextual() && isScreen(value.textValue());
            case BOOLEAN -> value.isBoolean();
            case PET_ENTRY -> value.isTextual() && PET_ENTRIES.contains(value.textValue());
            case NON_NEGATIVE -> value.isIntegralNumber() && value.canConvertToLong() && value.longValue() >= 0;
            case IDENTIFIER -> value.isIntegralNumber() && value.canConvertToLong() && value.longValue() > 0;
            case SIGNED -> value.isIntegralNumber() && value.canConvertToLong();
            case ITEM_CODE -> value.isTextual() && value.textValue().length() <= 100
                    && careItems.findByCode(value.textValue())
                            .filter(item -> item.getCode().equals(value.textValue())).isPresent();
            case DEFERRED -> false;
        };
    }

    public boolean acceptsTime(Instant occurredAt, Instant receivedAt) {
        return !occurredAt.isBefore(receivedAt.minus(Duration.ofDays(7)))
                && !occurredAt.isAfter(receivedAt.plus(Duration.ofMinutes(5)));
    }
}
