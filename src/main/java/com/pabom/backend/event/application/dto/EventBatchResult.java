package com.pabom.backend.event.application.dto;

import java.util.List;
import java.util.UUID;

public record EventBatchResult(int accepted, int duplicated, List<Rejected> rejected) {

    public record Rejected(UUID eventId, Reason reason) {
    }

    public enum Reason {
        UNKNOWN_EVENT, INVALID_PROPS, OUT_OF_RANGE
    }
}
