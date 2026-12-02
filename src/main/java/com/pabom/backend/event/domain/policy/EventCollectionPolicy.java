package com.pabom.backend.event.domain.policy;

import com.pabom.backend.event.domain.type.EventType;
import java.util.Set;

public final class EventCollectionPolicy {
    // IA v2에서 확정한 신규 수집 대상이다. 기존 이벤트 정의와 저장 데이터는 유지한다.
    private static final Set<EventType> ENABLED = Set.of(
            EventType.PET_REGISTRATION_STARTED, EventType.TODAY_VIEWED,
            EventType.TASK_COMPLETED, EventType.RECORD_CREATED_MANUAL);

    private EventCollectionPolicy() {}

    public static boolean isEnabled(EventType type) {
        return ENABLED.contains(type);
    }
}
