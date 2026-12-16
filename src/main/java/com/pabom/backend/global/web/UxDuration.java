package com.pabom.backend.global.web;

import com.fasterxml.jackson.databind.JsonNode;

public final class UxDuration {

    public static final int MAX_MS = 600_000;

    private UxDuration() {}

    public static Integer normalize(JsonNode value) {
        return value != null && value.isIntegralNumber() && value.canConvertToInt()
                ? normalize(value.intValue()) : null;
    }

    public static Integer normalize(Integer value) {
        return value != null && value >= 0 && value <= MAX_MS ? value : null;
    }
}
