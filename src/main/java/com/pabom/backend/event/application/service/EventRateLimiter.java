package com.pabom.backend.event.application.service;

import com.pabom.backend.event.domain.error.EventErrorCode;
import com.pabom.backend.global.error.BusinessException;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class EventRateLimiter {

    private final int limit;
    private final Duration window;
    private final Map<UUID, Bucket> devices = new HashMap<>();
    private final Map<UUID, Bucket> sessions = new HashMap<>();
    private Instant nextCleanup = Instant.MIN;

    public EventRateLimiter(@Value("${app.events.rate-limit.requests:60}") int limit,
                            @Value("${app.events.rate-limit.window:PT1M}") Duration window) {
        if (limit < 1 || window.isNegative() || window.isZero()) {
            throw new IllegalArgumentException("이벤트 요청 제한 설정이 올바르지 않습니다.");
        }
        this.limit = limit;
        this.window = window;
    }

    public synchronized void acquire(UUID deviceId, UUID sessionId, Instant now) {
        if (!now.isBefore(nextCleanup)) {
            devices.values().removeIf(bucket -> expired(bucket, now));
            sessions.values().removeIf(bucket -> expired(bucket, now));
            nextCleanup = now.plus(window);
        }
        Bucket device = current(devices, deviceId, now);
        Bucket session = current(sessions, sessionId, now);
        if (device.count() >= limit || session.count() >= limit) {
            throw new BusinessException(EventErrorCode.RATE_LIMITED);
        }
        devices.put(deviceId, device.increment());
        sessions.put(sessionId, session.increment());
    }

    private Bucket current(Map<UUID, Bucket> buckets, UUID id, Instant now) {
        Bucket bucket = buckets.get(id);
        return bucket == null || expired(bucket, now) ? new Bucket(now.plus(window), 0) : bucket;
    }

    private boolean expired(Bucket bucket, Instant now) {
        return !now.isBefore(bucket.expiresAt());
    }

    private record Bucket(Instant expiresAt, int count) {
        Bucket increment() {
            return new Bucket(expiresAt, count + 1);
        }
    }
}
