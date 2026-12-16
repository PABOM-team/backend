package com.pabom.backend.event.domain.policy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.NullNode;
import com.pabom.backend.event.domain.type.EventType;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.regex.Pattern;

public final class EventValidationPolicy {

    private static final Pattern SCREEN = Pattern.compile("SCR-[A-Za-z0-9][A-Za-z0-9_-]{0,95}");
    private static final Pattern DATE = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");

    private EventValidationPolicy() {}

    public static boolean isScreen(String value) {
        return SCREEN.matcher(value).matches();
    }

    public static JsonNode sanitize(EventType type, JsonNode props) {
        if (props == null || props.isNull()) {
            if (type != EventType.TODAY_VIEWED) {
                return null;
            }
            props = JsonNodeFactory.instance.objectNode();
        }
        // 허용 키만 새 객체에 복사해 잘못 전송한 이름, 메모 및 중첩 개인정보가 남지 않게 한다.
        var clean = JsonNodeFactory.instance.objectNode();
        if (type == EventType.PET_REGISTRATION_STARTED && props.has("entry")) {
            clean.put("entry", entry(props.get("entry")));
        }
        if (type == EventType.TODAY_VIEWED) {
            for (var field : type.clientProps().entrySet()) {
                String key = field.getKey();
                JsonNode value = props.path(key);
                clean.set(key, switch (field.getValue()) {
                    case NON_NEGATIVE -> value.isIntegralNumber() && value.canConvertToInt() && value.intValue() >= 0
                            ? value : NullNode.getInstance();
                    case VIEW_DATE -> validDate(value) ? value : NullNode.getInstance();
                    default -> throw new IllegalStateException("오늘 화면 이벤트 속성 정의가 올바르지 않습니다.");
                });
            }
        }
        return clean;
    }

    private static String entry(JsonNode value) {
        return switch (value.asText("").toUpperCase(Locale.ROOT)) {
            case "WELCOME" -> "WELCOME";
            case "PETS_EMPTY" -> "PETS_EMPTY";
            case "PETS_LIST" -> "PETS_LIST";
            case "HANDOVER" -> "HANDOVER";
            default -> "UNKNOWN";
        };
    }

    private static boolean validDate(JsonNode value) {
        if (!value.isTextual() || !DATE.matcher(value.textValue()).matches()) {
            return false;
        }
        try {
            return LocalDate.parse(value.textValue()).getYear() >= 1;
        } catch (DateTimeParseException exception) {
            return false;
        }
    }

    public static boolean hasClockSkew(Instant occurredAt, Instant receivedAt) {
        return Duration.between(occurredAt, receivedAt).abs().compareTo(Duration.ofHours(24)) > 0;
    }
}
