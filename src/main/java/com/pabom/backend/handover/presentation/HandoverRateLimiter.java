package com.pabom.backend.handover.presentation;

import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.handover.domain.HandoverError;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class HandoverRateLimiter {
    private final Clock clock;
    private final int perAddress;
    private final int totalLimit;
    private final Map<String, Integer> requests = new HashMap<>();
    private Instant resetAt = Instant.MIN;
    private int total;

    HandoverRateLimiter(Clock clock,
            @Value("${app.handover.preview-requests-per-minute:60}") int perAddress,
            @Value("${app.handover.preview-total-per-minute:3000}") int totalLimit) {
        if (perAddress < 1 || totalLimit < perAddress) {
            throw new IllegalArgumentException("Invalid handover preview limits");
        }
        this.clock = clock;
        this.perAddress = perAddress;
        this.totalLimit = totalLimit;
    }

    synchronized void acquire(String address) {
        Instant now = clock.instant();
        if (!now.isBefore(resetAt)) {
            requests.clear();
            total = 0;
            resetAt = now.plusSeconds(60);
        }
        int count = requests.getOrDefault(address, 0);
        if (count >= perAddress || total >= totalLimit) throw new BusinessException(HandoverError.RATE_LIMITED);
        requests.put(address, count + 1);
        total++;
    }
}
