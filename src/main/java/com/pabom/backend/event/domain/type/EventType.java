package com.pabom.backend.event.domain.type;

import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

public enum EventType {
    PAGE_VIEWED("EV-01", Map.of("screen_id", PropKind.SCREEN, "referrer_screen", PropKind.SCREEN)),
    LOGIN_SUCCEEDED("EV-02", Set.of("is_new_user")),
    SIGNUP_COMPLETED("EV-03", Set.of("marketing_opt_in")),
    PET_REGISTRATION_STARTED("EV-04", Map.of("entry", PropKind.PET_ENTRY)),
    PET_REGISTERED("EV-05", Set.of("species_code", "stage_certainty", "acquisition_type", "has_photo")),
    ROUTINE_REVIEWED("EV-06", Map.of("changed_count", PropKind.NON_NEGATIVE)),
    ROUTINE_MODIFIED("EV-07", Set.of("item_code", "change_type", "reason_code")),
    TODAY_VIEWED("EV-08", Map.of("due_count", PropKind.NON_NEGATIVE, "overdue_count", PropKind.NON_NEGATIVE, "done_count", PropKind.NON_NEGATIVE, "view_date", PropKind.VIEW_DATE)),
    TASK_CHECK_OPENED("EV-09", Map.of("routine_id", PropKind.IDENTIFIER, "item_code", PropKind.ITEM_CODE)),
    TASK_COMPLETED("EV-10", Set.of("item_code", "outcome", "has_value", "duration_ms")),
    TASK_DEFERRED("EV-11", Set.of("item_code", "type", "days")),
    RECORD_CREATED_MANUAL("EV-12", Set.of("item_code", "backdated", "duration_ms")),
    HISTORY_VIEWED("EV-13", Map.of("filter_item", PropKind.ITEM_CODE, "filter_pet", PropKind.DEFERRED, "filter_period", PropKind.DEFERRED)),
    RECORD_DETAIL_OPENED("EV-14", Map.of("item_code", PropKind.ITEM_CODE, "age_days", PropKind.NON_NEGATIVE)),
    RECORD_CHANGED("EV-15", Set.of("change_type", "fields")),
    REPORT_TASK_CREATED("EV-16", Set.of("report_type", "trigger")),
    REPORT_PREP_VIEWED("EV-17", Map.of("report_type", PropKind.DEFERRED, "days_left", PropKind.SIGNED)),
    REPORT_FIELD_COPIED("EV-18", Map.of("report_type", PropKind.DEFERRED, "field", PropKind.DEFERRED)),
    WIMS_LINK_CLICKED("EV-19", Map.of("report_type", PropKind.DEFERRED)),
    REPORT_STATUS_CHANGED("EV-20", Set.of("report_type", "from", "to")),
    HANDOVER_CARD_CREATED("EV-21", Set.of("include_routines", "include_history_days")),
    HANDOVER_CARD_VIEWED("EV-22", Map.of("logged_in", PropKind.BOOLEAN)),
    HANDOVER_CARD_ACCEPTED("EV-23", Set.of()),
    LEGAL_GUIDE_VIEWED("EV-24", Map.of("entry", PropKind.DEFERRED));

    private static final Map<String, EventType> BY_NAME = Arrays.stream(values())
            .collect(Collectors.toUnmodifiableMap(EventType::eventName, Function.identity()));

    private final String code;
    private final EventSource source;
    private final Set<String> allowedKeys;
    private final Map<String, PropKind> clientProps;

    EventType(String code, Set<String> allowedKeys) {
        this(code, EventSource.SERVER, allowedKeys, Map.of());
    }

    EventType(String code, Map<String, PropKind> clientProps) {
        this(code, EventSource.CLIENT, clientProps.keySet(), clientProps);
    }

    EventType(String code, EventSource source, Set<String> allowedKeys, Map<String, PropKind> clientProps) {
        this.code = code;
        this.source = source;
        this.allowedKeys = allowedKeys;
        this.clientProps = clientProps;
    }

    public static EventType fromName(String name) {
        return BY_NAME.get(name);
    }

    public String eventName() {
        return name().toLowerCase(Locale.ROOT);
    }

    public String code() {
        return code;
    }

    public EventSource source() {
        return source;
    }

    public Set<String> allowedKeys() {
        return allowedKeys;
    }

    public Map<String, PropKind> clientProps() {
        return clientProps;
    }

    public enum PropKind {
        SCREEN, BOOLEAN, PET_ENTRY, NON_NEGATIVE, IDENTIFIER, ITEM_CODE, SIGNED, VIEW_DATE, DEFERRED
    }
}
