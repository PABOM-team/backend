package com.pabom.backend.user.application.service;

import com.pabom.backend.global.monitoring.OperationalEvents;
import com.pabom.backend.global.monitoring.OperationalEvents.Operation;
import com.pabom.backend.agreement.domain.repository.UserAgreementRepository;
import com.pabom.backend.event.domain.repository.LoginEventRepository;
import com.pabom.backend.file.application.service.FileCleanupService;
import com.pabom.backend.file.infrastructure.persistence.FileJpaRepository;
import com.pabom.backend.notification.domain.repository.NotificationLogRepository;
import com.pabom.backend.notification.domain.repository.NotificationSettingRepository;
import com.pabom.backend.notification.domain.repository.PushTokenRepository;
import com.pabom.backend.pet.domain.repository.PetRepository;
import com.pabom.backend.record.infrastructure.persistence.CareRecordJpaRepository;
import com.pabom.backend.record.infrastructure.persistence.CareRecordRevisionJpaRepository;
import com.pabom.backend.record.infrastructure.persistence.RoutineJpaRepository;
import com.pabom.backend.user.domain.entity.WithdrawalCleanupJob;
import com.pabom.backend.user.domain.repository.RefreshTokenRepository;
import com.pabom.backend.user.domain.type.CleanupJobStatus;
import com.pabom.backend.user.infrastructure.persistence.WithdrawalCleanupJobJpaRepository;
import com.pabom.backend.user.domain.repository.UserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
@Slf4j
public class WithdrawalCleanupService {

    private static final int BATCH_SIZE = 50;

    private final WithdrawalCleanupJobJpaRepository jobRepository;
    private final FileCleanupService fileCleanup;
    private final FileJpaRepository files;
    private final PetRepository petRepository;
    private final CareRecordRevisionJpaRepository recordRevisionRepository;
    private final CareRecordJpaRepository recordRepository;
    private final RoutineJpaRepository routineRepository;
    private final UserAgreementRepository agreementRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final LoginEventRepository loginEventRepository;
    private final PushTokenRepository pushTokenRepository;
    private final NotificationSettingRepository notificationSettingRepository;
    private final NotificationLogRepository notificationLogRepository;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final UserRepository users;

    public void processDueJobs() {
        Instant now = clock.instant();
        List<Long> jobIds = jobRepository
                .findByStatusInAndNextAttemptAtLessThanEqualOrderByCreatedAt(
                        List.of(CleanupJobStatus.PENDING, CleanupJobStatus.FAILED,
                                CleanupJobStatus.PROCESSING),
                        now,
                        PageRequest.of(0, BATCH_SIZE)
                ).stream().map(WithdrawalCleanupJob::getId).toList();
        jobIds.forEach(this::process);
    }

    public void process(Long jobId) {
        try {
            Long userId = transactions.execute(status -> {
                WithdrawalCleanupJob job = jobRepository.findByIdForUpdate(jobId)
                        .orElseThrow(() -> new IllegalStateException(
                                "Cleanup job not found: " + jobId));
                Instant now = clock.instant();
                if (job.getStatus() == CleanupJobStatus.COMPLETED
                        || (job.getStatus() == CleanupJobStatus.PROCESSING
                        && job.getNextAttemptAt().isAfter(now))) {
                    return null;
                }
                job.start(now);
                return job.getUserId();
            });
            if (userId == null) {
                return;
            }

            transactions.executeWithoutResult(status -> {
                users.findByIdForUpdate(userId).orElseThrow();
                // 탈퇴의 24시간 정책을 유지하기 위해 개체 보존 기간과 무관하게 참조부터 정리한다.
                List<Long> petIds = petRepository.findAllIncludingDeletedByUserId(userId).stream()
                        .map(com.pabom.backend.pet.domain.entity.Pet::getId).toList();
                recordRevisionRepository.deleteAllByUserId(userId);
                recordRepository.deleteAllByUserId(userId);
                routineRepository.deleteAllByPetIdIn(petIds);
                if (!petIds.isEmpty()) files.detachAlbums(petIds);
                petRepository.deleteAllByUserId(userId);
                agreementRepository.deleteAllByUserId(userId);
                refreshTokenRepository.deleteAllByUserId(userId);
                loginEventRepository.anonymizeByUserId(userId);
                pushTokenRepository.deleteAllByUserId(userId);
                notificationSettingRepository.deleteByUserId(userId);
                notificationLogRepository.deleteAllByUserId(userId);
                fileCleanup.registerWithdrawnOwner(userId);
            });

            // DB 참조가 커밋된 다음 즉시 파일을 처리한다. 미등록 파일의 유예 시간도 기다리지 않는다.
            if (!fileCleanup.processWithdrawnOwner(userId)) {
                throw new FileCleanupPending();
            }
            transactions.executeWithoutResult(status -> requiredJob(jobId).complete(clock.instant()));
        } catch (RuntimeException failure) {
            if (!(failure instanceof FileCleanupPending)) {
                OperationalEvents.taskFailed(Operation.WITHDRAWAL_CLEANUP, failure);
            }
            log.warn("Withdrawal cleanup failed. jobId={}", jobId, failure);
            transactions.executeWithoutResult(status -> {
                WithdrawalCleanupJob job = requiredJob(jobId);
                if (job.getStatus() != CleanupJobStatus.COMPLETED) {
                    job.fail(clock.instant(), failure);
                }
                if (Duration.between(job.getCreatedAt(), clock.instant()).toHours() >= 20) {
                    log.error("Withdrawal cleanup is approaching its 24-hour deadline. jobId={}", jobId);
                }
            });
        }
    }

    private WithdrawalCleanupJob requiredJob(Long jobId) {
        return jobRepository.findById(jobId)
                .orElseThrow(() -> new IllegalStateException("Cleanup job not found: " + jobId));
    }

    private static class FileCleanupPending extends IllegalStateException {

        FileCleanupPending() {
            super("Withdrawal file cleanup remains pending");
        }
    }
}
