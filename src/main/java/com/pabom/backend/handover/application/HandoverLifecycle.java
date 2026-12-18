package com.pabom.backend.handover.application;

import com.pabom.backend.file.application.service.FileCleanupService;
import com.pabom.backend.global.monitoring.OperationalEvents;
import com.pabom.backend.global.monitoring.OperationalEvents.Operation;
import com.pabom.backend.handover.domain.HandoverCard;
import com.pabom.backend.handover.domain.HandoverStatus;
import com.pabom.backend.handover.infrastructure.HandoverCardRepository;
import com.pabom.backend.handover.infrastructure.HandoverPhotoReferenceRepository;
import com.pabom.backend.handover.infrastructure.HandoverReceiptRepository;
import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
public class HandoverLifecycle {
    private final HandoverCardRepository cards;
    private final HandoverPhotoReferenceRepository references;
    private final HandoverReceiptRepository receipts;
    private final FileCleanupService fileCleanup;
    private final TransactionTemplate transactions;
    private final Clock clock;

    @Transactional(propagation = Propagation.MANDATORY)
    public void close(HandoverCard card, HandoverStatus status, Instant now) {
        var released = references.findFileIds(card.getId());
        card.close(status, now);
        references.deleteReferences(card.getId());
        fileCleanup.registerReleasedFiles(released);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void revokeForPet(Long petId, Instant now) {
        cards.lockActiveByPet(petId).ifPresent(card -> revokeOrExpire(card, now));
        receipts.deleteForPet(petId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void withdraw(Long userId, Instant now) {
        // 본인이 수신한 등록 응답과 본인이 보낸 카드를 각자의 소유 관계로 정리한다.
        receipts.deleteForReceiver(userId);
        for (HandoverCard card : cards.lockAllBySender(userId)) {
            if (card.getStatus() == HandoverStatus.ACTIVE) revokeOrExpire(card, now);
            cards.delete(card);
        }
    }

    private void revokeOrExpire(HandoverCard card, Instant now) {
        var status = card.statusAt(now) == HandoverStatus.EXPIRED ? HandoverStatus.EXPIRED : HandoverStatus.REVOKED;
        close(card, status, now);
    }

    @Scheduled(fixedDelayString = "${app.handover.cleanup-interval-ms:60000}",
            initialDelayString = "${app.handover.cleanup-interval-ms:60000}")
    public void expireDue() {
        OperationalEvents.runScheduled(Operation.HANDOVER_EXPIRATION, this::expireDueCards);
    }

    private void expireDueCards() {
        var ids = cards.findExpired(clock.instant(), PageRequest.of(0, 50));
        for (Long id : ids) {
            transactions.executeWithoutResult(transaction -> cards.lockById(id).ifPresent(card -> {
                Instant now = clock.instant();
                if (card.getStatus() == HandoverStatus.ACTIVE && card.statusAt(now) == HandoverStatus.EXPIRED) {
                    close(card, HandoverStatus.EXPIRED, now);
                }
            }));
        }
    }
}
