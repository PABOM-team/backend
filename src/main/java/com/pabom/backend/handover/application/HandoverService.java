package com.pabom.backend.handover.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.pabom.backend.auth.domain.error.AuthErrorCode;
import com.pabom.backend.careguideline.application.result.PetRoutineResult;
import com.pabom.backend.careguideline.application.service.InitialRoutineCreationService;
import com.pabom.backend.careguideline.application.service.PetRoutineQueryService;
import com.pabom.backend.careguideline.application.service.RoutineDueDateCalculator;
import com.pabom.backend.file.application.port.FileStoragePort;
import com.pabom.backend.file.application.service.FileUploadService;
import com.pabom.backend.file.application.service.SharedPhotoService;
import com.pabom.backend.file.domain.type.FilePurpose;
import com.pabom.backend.file.domain.type.FileStatus;
import com.pabom.backend.file.infrastructure.persistence.FileJpaRepository;
import com.pabom.backend.global.error.BaseErrorCode;
import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.handover.domain.*;
import com.pabom.backend.handover.infrastructure.*;
import com.pabom.backend.handover.presentation.HandoverDtos.*;
import com.pabom.backend.pet.application.result.PetResult;
import com.pabom.backend.pet.application.service.PetValidator;
import com.pabom.backend.pet.domain.entity.Pet;
import com.pabom.backend.pet.domain.error.PetErrorCode;
import com.pabom.backend.pet.domain.repository.PetRepository;
import com.pabom.backend.pet.domain.type.Certainty;
import com.pabom.backend.pet.domain.type.PetStatus;
import com.pabom.backend.record.domain.entity.CareRecord;
import com.pabom.backend.record.domain.entity.Routine;
import com.pabom.backend.record.infrastructure.persistence.CareRecordJpaRepository;
import com.pabom.backend.record.infrastructure.persistence.RoutineJpaRepository;
import com.pabom.backend.user.domain.aggregate.User;
import com.pabom.backend.user.domain.repository.UserRepository;
import com.pabom.backend.user.domain.type.UserStatus;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
@Transactional(isolation = Isolation.READ_COMMITTED)
public class HandoverService {
    private static final SecureRandom RANDOM = new SecureRandom();

    private final HandoverCardRepository cards;
    private final HandoverPhotoReferenceRepository references;
    private final HandoverReceiptRepository receipts;
    private final HandoverSnapshots snapshots;
    private final HandoverLifecycle lifecycle;
    private final UserRepository users;
    private final PetRepository pets;
    private final PetValidator petValidator;
    private final SharedPhotoService sharedPhoto;
    private final FileJpaRepository files;
    private final FileStoragePort storage;
    private final CareRecordJpaRepository records;
    private final RoutineJpaRepository routines;
    private final InitialRoutineCreationService initialRoutines;
    private final PetRoutineQueryService routineQuery;
    private final RoutineDueDateCalculator dueDates;
    private final Clock clock;
    private final ObjectMapper mapper;

    @Value("${app.handover.frontend-url}")
    private String frontendUrl;

    public Created create(Long senderId, CreateRequest request) {
        requireActive(lockUser(senderId));
        if (request.clientRequestId() == null || request.petId() == null || !Boolean.TRUE.equals(request.consentAgreed())) {
            throw error(AuthErrorCode.VALIDATION_FAILED);
        }
        String requestId = request.clientRequestId().toString();
        String requestHash = hash(json(request));
        var existing = cards.findBySenderIdAndRequestId(senderId, requestId);
        if (existing.isPresent()) {
            verifyReplay(existing.get().getRequestHash(), requestHash);
            var card = existing.get();
            // 종료된 카드의 스냅샷은 정리되므로 저장된 집계로 재응답한다.
            int routineCount = card.getSnapshot() == null ? card.getRoutineCount()
                    : (int) read(card.getSnapshot(), HandoverSnapshot.class).activeRoutines().count();
            return created(card, clock.instant(), routineCount);
        }
        Pet pet = pets.findActiveByIdAndUserIdForUpdate(request.petId(), senderId)
                .filter(p -> p.getStatus() == PetStatus.ACTIVE)
                .orElseThrow(() -> error(PetErrorCode.PET_NOT_FOUND));
        Instant now = clock.instant();
        LocalDate today = dueDates.toServiceDate(now);
        LocalDate date = request.handoverDate() == null ? today : request.handoverDate();
        if (date.isBefore(today)) {
            throw error(AuthErrorCode.VALIDATION_FAILED);
        }
        ShareRequest share = request.share();
        boolean shareRoutines = share == null || !Boolean.FALSE.equals(share.routines());
        long days = share == null || share.recordDays() == null ? 14 : share.recordDays();
        List<Long> selected = share == null || share.photoIds() == null ? List.of() : share.photoIds();
        if ((days != 0 && days != 14 && days != 28) || selected.size() > 10
                || selected.stream().anyMatch(id -> id == null || id <= 0)
                || new HashSet<>(selected).size() != selected.size()) {
            throw error(AuthErrorCode.VALIDATION_FAILED);
        }
        var activeCard = cards.lockActiveByPet(pet.getId());
        HandoverSnapshot snapshot = snapshots.capture(pet, shareRoutines, (int) days, selected, now);
        activeCard.ifPresent(previous -> {
            var status = previous.statusAt(now) == HandoverStatus.EXPIRED ? HandoverStatus.EXPIRED : HandoverStatus.REVOKED;
            lifecycle.close(previous, status, now);
        });
        String code = nextCode();
        int routineCount = (int) snapshot.activeRoutines().count();
        HandoverCard card = cards.save(new HandoverCard(code, hash(code), senderId, pet.getId(), requestId, requestHash,
                pet.getName(), date, shareRoutines, (int) days, Boolean.TRUE.equals(request.shareSenderNickname()),
                selected.size(), snapshot.representativeId() != null, routineCount,
                snapshot.history().size(), json(snapshot), now));
        references.saveAll(snapshot.fileIds().map(id -> new HandoverPhotoReference(card.getId(), id)).toList());
        return created(card, now, routineCount);
    }

    public Preview preview(String code, Long viewerId) {
        HandoverCard card = lockCard(code);
        Instant now = clock.instant();
        HandoverStatus status = card.statusAt(now);
        if (status != HandoverStatus.ACTIVE) {
            if (card.getStatus() == HandoverStatus.ACTIVE) lifecycle.close(card, status, now);
            return new InactivePreview(code, status, atKst(card.getExpiresAt()), false, CannotAcceptReason.NOT_ACTIVE);
        }
        HandoverSnapshot snapshot = read(card.getSnapshot(), HandoverSnapshot.class);
        String nickname = card.isShareNickname() ? users.findById(card.getSenderId()).map(User::getNickname).orElse(null) : null;
        Long activeViewer = viewerId != null && users.findById(viewerId)
                .filter(user -> user.getStatus() == UserStatus.ACTIVE).isPresent() ? viewerId : null;
        CannotAcceptReason reason = activeViewer == null ? CannotAcceptReason.LOGIN_REQUIRED
                : activeViewer.equals(card.getSenderId()) ? CannotAcceptReason.SELF : null;
        Duration validity = Duration.between(now, card.getExpiresAt());
        if (validity.compareTo(FileUploadService.DOWNLOAD_URL_VALIDITY) > 0) {
            validity = FileUploadService.DOWNLOAD_URL_VALIDITY;
        }
        Duration photoValidity = validity;
        Photo representative = snapshot.representativeId() == null ? null
                : new Photo(photoUrl(snapshot.representativeId(), card.getSenderId(), photoValidity));
        var photos = snapshot.photos().stream().map(photo ->
                new AlbumPhoto(photo.fileId(), photoUrl(photo.fileId(), card.getSenderId(), photoValidity))).toList();
        card.viewed(now);
        return new ActivePreview(code, status, atKst(card.getExpiresAt()), card.getHandoverDate(), nickname,
                snapshot.pet(), representative, snapshot.routines() == null ? null : snapshot.activeRoutines()
                        .map(HandoverSnapshot.ChecklistItem::preview).toList(),
                card.getRecordDays(), card.getHistoryCount(), snapshot.history().stream()
                        .map(HandoverSnapshot.RecordItem::preview).toList(),
                photos, reason == null, reason);
    }

    public AcceptedRegistration accept(String code, Long receiverId, AcceptRequest request) {
        validateCode(code);
        if (request.clientRequestId() == null) throw error(AuthErrorCode.VALIDATION_FAILED);
        String requestId = request.clientRequestId().toString();
        String requestHash = hash(code + ":" + json(request));
        Long senderId = cards.findSenderByCodeHash(hash(code)).orElse(null);
        // 모든 수락 경로가 두 사용자 행을 같은 순서로 잠근다. 개체 삭제와 탈퇴도 사용자 행에서 시작한다.
        User receiver;
        if (senderId != null && senderId < receiverId) {
            lockUser(senderId);
            receiver = lockUser(receiverId);
        } else {
            receiver = lockUser(receiverId);
            if (senderId != null && !senderId.equals(receiverId)) lockUser(senderId);
        }
        requireActive(receiver);
        var receipt = receipts.findByReceiverIdAndRequestId(receiverId, requestId);
        if (receipt.isPresent()) {
            verifyReplay(receipt.get().getRequestHash(), requestHash);
            return read(receipt.get().getResponse(), AcceptedRegistration.class);
        }
        HandoverCard card = lockCard(code);
        if (card.getStatus() == HandoverStatus.ACCEPTED) throw error(HandoverError.HANDOVER_ALREADY_ACCEPTED);
        Instant now = clock.instant();
        if (card.statusAt(now) != HandoverStatus.ACTIVE) throw error(HandoverError.HANDOVER_NOT_ACTIVE);
        if (card.getSenderId().equals(receiverId)) throw error(AuthErrorCode.VALIDATION_FAILED);
        HandoverSnapshot snapshot = read(card.getSnapshot(), HandoverSnapshot.class);
        Pet pet = register(receiverId, request, card, snapshot, now);
        copyHistory(receiverId, pet.getId(), snapshot, now);
        boolean imported = snapshot.routines() != null && (Boolean.TRUE.equals(request.importRoutines())
                || (request.importRoutines() == null && !snapshot.routines().isEmpty()));
        if (imported) {
            routines.saveAll(snapshot.routines().stream().map(item -> {
                var dueAt = dueDates.firstDueForHandover(item.itemCode(), item.active(), item.preview().intervalDays(), now);
                return Routine.handover(pet.getId(), item.itemId(), item.preview().intervalDays(), item.active(),
                        item.versionId(), item.foodName(), dueAt == null ? null : dueDates.toServiceDate(dueAt), dueAt, now);
            }).toList());
        } else {
            initialRoutines.createIfApplicable(pet, now);
        }
        var result = new AcceptedRegistration(PetResult.from(pet), routineQuery.get(receiverId, pet.getId()), imported);
        receipts.save(new HandoverReceipt(receiverId, requestId, requestHash, hash(code), pet.getId(), json(result)));
        lifecycle.close(card, HandoverStatus.ACCEPTED, now);
        return result;
    }

    @Transactional(readOnly = true, isolation = Isolation.READ_COMMITTED)
    public Sent list(Long senderId, HandoverStatus filter) {
        requireActive(users.findById(senderId).orElseThrow(() -> error(AuthErrorCode.TOKEN_INVALID)));
        Instant now = clock.instant();
        return new Sent(cards.findAllBySenderIdOrderByCreatedAtDescIdDesc(senderId).stream()
                .filter(card -> filter == null || card.statusAt(now) == filter)
                .map(card -> sentItem(card, now)).toList());
    }

    public Revoked revoke(Long senderId, String code) {
        requireActive(lockUser(senderId));
        validateCode(code);
        if (cards.findSenderByCodeHash(hash(code)).filter(senderId::equals).isEmpty()) {
            throw error(HandoverError.HANDOVER_NOT_FOUND);
        }
        HandoverCard card = lockCard(code);
        Instant now = clock.instant();
        if (card.statusAt(now) != HandoverStatus.ACTIVE) throw error(HandoverError.HANDOVER_NOT_ACTIVE);
        lifecycle.close(card, HandoverStatus.REVOKED, now);
        return new Revoked(code, HandoverStatus.REVOKED, atKst(now));
    }

    private Pet register(Long receiverId, AcceptRequest request, HandoverCard card, HandoverSnapshot snapshot, Instant now) {
        PreviewPet original = snapshot.pet();
        String name = petValidator.normalizeName(request.name() == null ? original.name() : request.name());
        LocalDate hatched = request.hatchedOn() == null ? original.hatchedOn() : request.hatchedOn();
        LocalDate acquired = request.acquiredOn() == null ? card.getHandoverDate() : request.acquiredOn();
        petValidator.validateHatchedAt(hatched, dueDates.toServiceDate(now));
        petValidator.validateAdoptedAt(acquired, dueDates.toServiceDate(now));
        Certainty certainty = request.stageCertainty() == null ? original.lifeStage().certainty() : request.stageCertainty();
        Long stageId = request.lifeStageId();
        if (stageId == null && certainty != Certainty.UNKNOWN) stageId = original.lifeStage().id();
        petValidator.validateLifeStage(stageId, certainty);
        var morphs = petValidator.resolveMorphs(original.species().id(), snapshot.morphIds());
        Long representative = snapshot.representativeId() == null ? null
                : sharedPhoto.copy(snapshot.representativeId(), card.getSenderId(), receiverId, FilePurpose.PET_PHOTO,
                        null, null, now).getId();
        Pet pet = Pet.create(receiverId, UUID.randomUUID().toString(), original.species().id(), name, morphs,
                snapshot.customMorph(), hatched, acquired, stageId, certainty, original.sex(), snapshot.sexCertainty(),
                representative, now);
        pet.markReceived();
        pets.save(pet);
        snapshot.photos().forEach(photo -> sharedPhoto.copy(photo.fileId(), card.getSenderId(), receiverId,
                FilePurpose.HANDOVER_PHOTO, pet.getId(), photo.date(), now));
        return pet;
    }

    private void copyHistory(Long recipient, Long petId, HandoverSnapshot snapshot, Instant now) {
        if (snapshot.history().isEmpty()) return;
        records.saveAll(snapshot.history().stream().map(item -> {
            String requestId = UUID.randomUUID().toString();
            var info = item.preview();
            return CareRecord.handover(recipient, petId, item.itemId(), requestId, hash(requestId), info.outcome(),
                    info.occurredAt().toInstant(), item.precision(), info.feedingOutcome(), info.valueNum(),
                    item.detailJson(), item.memo(), item.skipReason(), item.guidelineVersionId(), item.versionLabel(), now);
        }).toList());
    }

    private SentItem sentItem(HandoverCard card, Instant now) {
        HandoverStatus status = card.statusAt(now);
        String representative;
        if (status == HandoverStatus.ACTIVE) {
            Long photoId = read(card.getSnapshot(), HandoverSnapshot.class).representativeId();
            representative = photoId == null ? null : photoUrl(photoId, card.getSenderId(), FileUploadService.DOWNLOAD_URL_VALIDITY);
        } else {
            representative = pets.findByIdAndUserId(card.getPetId(), card.getSenderId())
                    .map(Pet::getPhotoFileId)
                    .flatMap(id -> files.findDownloadable(id, card.getSenderId(), FileStatus.DELETED, now))
                    .map(file -> storage.createDownloadUrl(file.getStorageKey(), FileUploadService.DOWNLOAD_URL_VALIDITY))
                    .orElse(null);
        }
        return new SentItem(card.getCode(), status == HandoverStatus.ACTIVE ? url(card.getCode()) : null,
                new SentPet(card.getPetId(), card.getPetName(), representative), status, card.getHandoverDate(),
                new ShareSummary(card.isShareRoutines(), card.getRecordDays(), card.getPhotoCount()),
                card.isShareNickname(), atKst(card.getCreatedAt()), atKst(card.getExpiresAt()), card.getViewCount(),
                atKst(card.getAcceptedAt()), atKst(card.getRevokedAt()));
    }

    private Created created(HandoverCard card, Instant now, int routineCount) {
        return new Created(card.getCode(), url(card.getCode()), card.statusAt(now), atKst(card.getExpiresAt()),
                new SnapshotPreview(routineCount, card.getHistoryCount(), card.isHasPhoto(), card.getPhotoCount()));
    }

    private String photoUrl(Long fileId, Long ownerId, Duration validity) {
        return files.findByIdAndOwnerIdAndStatusNot(fileId, ownerId, FileStatus.DELETED)
                .map(file -> storage.createDownloadUrl(file.getStorageKey(), validity)).orElse(null);
    }

    private String url(String code) { return frontendUrl.replaceAll("/+$", "") + "/h/" + code; }
    private OffsetDateTime atKst(Instant time) {
        return time == null ? null : time.atZone(HandoverSnapshots.ZONE).toOffsetDateTime();
    }

    private void verifyReplay(String stored, String requested) {
        if (!stored.equals(requested)) throw error(AuthErrorCode.VALIDATION_FAILED);
    }

    private User lockUser(Long id) {
        return users.findByIdForUpdate(id).orElseThrow(() -> error(AuthErrorCode.TOKEN_INVALID));
    }

    private void requireActive(User user) {
        if (user.isWithdrawn()) throw error(AuthErrorCode.USER_WITHDRAWN);
        if (user.getStatus() != UserStatus.ACTIVE) throw error(HandoverError.TERMS_NOT_AGREED);
    }

    private void validateCode(String code) {
        if (code == null || !code.matches("[A-Za-z0-9_-]{12}")) throw error(HandoverError.HANDOVER_NOT_FOUND);
    }

    private HandoverCard lockCard(String code) {
        validateCode(code);
        return cards.lockByCodeHash(hash(code)).filter(card -> card.getCode().equals(code))
                .orElseThrow(() -> error(HandoverError.HANDOVER_NOT_FOUND));
    }

    private String nextCode() {
        String code;
        do {
            byte[] bytes = new byte[9];
            RANDOM.nextBytes(bytes);
            code = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        } while (cards.existsByCodeHash(hash(code)) || receipts.existsByCodeHash(hash(code)));
        return code;
    }

    private String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private String json(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Could not encode handover data");
        }
    }

    private <T> T read(String value, Class<T> type) {
        try {
            return mapper.readerFor(type).without(DeserializationFeature.ADJUST_DATES_TO_CONTEXT_TIME_ZONE).readValue(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Could not decode handover data");
        }
    }

    private BusinessException error(BaseErrorCode code) { return new BusinessException(code); }

    public record AcceptedRegistration(PetResult pet, List<PetRoutineResult> routines, boolean routinesImported) {}
}
