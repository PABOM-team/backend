package com.pabom.backend.record.application.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.pabom.backend.auth.domain.error.AuthErrorCode;
import com.pabom.backend.careguideline.application.service.RoutineDueDateCalculator;
import com.pabom.backend.event.application.service.ServerEventRecorder;
import com.pabom.backend.event.domain.type.EventType;
import com.pabom.backend.file.application.port.FileStoragePort;
import com.pabom.backend.file.application.service.FileCleanupService;
import com.pabom.backend.file.domain.entity.File;
import com.pabom.backend.file.application.service.PhotoUsageService;
import com.pabom.backend.file.domain.type.FilePurpose;
import com.pabom.backend.file.domain.type.FileStatus;
import com.pabom.backend.file.infrastructure.persistence.FileJpaRepository;
import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.pet.domain.entity.Pet;
import com.pabom.backend.pet.domain.error.PetErrorCode;
import com.pabom.backend.pet.domain.type.PetStatus;
import com.pabom.backend.pet.infrastructure.persistence.PetJpaRepository;
import com.pabom.backend.record.domain.entity.*;
import com.pabom.backend.record.domain.error.RecordErrorCode;
import com.pabom.backend.record.domain.type.*;
import com.pabom.backend.record.infrastructure.persistence.*;
import com.pabom.backend.record.presentation.request.*;
import com.pabom.backend.record.presentation.response.*;
import jakarta.persistence.criteria.Predicate;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class RecordService {
    private static final Duration RECORD_PHOTO_URL_VALIDITY = Duration.ofMinutes(10);
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final Instant MIN_OCCURRED_AT = LocalDate.of(2000, 1, 1).atStartOfDay(KST).toInstant();

    private static final Pattern CONTACT = Pattern.compile("(?i)(?:[\\w.%+-]+@[\\w.-]+\\.[a-z]{2,}|(?:\\+?82[- .]?)?0?1[016789][- .]?\\d{3,4}[- .]?\\d{4})");

    private final CareRecordJpaRepository records;
    private final CareRecordRevisionJpaRepository revisions;
    private final CareItemJpaRepository items;
    private final RoutineJpaRepository routines;
    private final PetJpaRepository pets;
    private final FileJpaRepository files;
    private final FileStoragePort storage;
    private final FileCleanupService fileCleanup;
    private final ObjectMapper objectMapper;
    private final ServerEventRecorder serverEvents;
    private final Clock clock;
    private final PhotoUsageService photoUsage;
    private final RoutineDueDateCalculator dueDates;
    private final FeedingOutcomePolicy feedingOutcomes;

    @Transactional
    public RecordMutationResponse create(Long userId, CreateRecordRequest request) {
        photoUsage.lockOwner(userId);
        Pet pet = ownedPetForUpdate(userId, request.petId());
        // uxDurationMs를 포함한 기존 요청 해시로 재시도를 판별하고, 기존 기록을 반환할 때 이벤트를 추가하지 않는다.
        String hash = requestHash(request);
        Optional<CareRecord> replay = records.findByUserIdAndClientRequestId(userId, request.clientRequestId().toString());
        if (replay.isPresent()) {
            if (!replay.get().getRequestHash().equals(hash)) throw error(RecordErrorCode.CLIENT_REQUEST_ID_REUSED);
            Routine routine = replay.get().getRoutineId() == null ? null
                    : routines.findById(replay.get().getRoutineId()).orElse(null);
            return new RecordMutationResponse(toRecord(replay.get()), currentRoutine(routine));
        }
        if (pet.getStatus() != PetStatus.ACTIVE) throw error(RecordErrorCode.PET_NOT_ACTIVE);
        CareItem item = item(request.itemCode());
        TimePrecision precision = request.timePrecision() == null ? TimePrecision.EXACT : request.timePrecision();
        Instant occurredAt = normalize(request.occurredAt(), precision);
        validateOccurredAt(occurredAt, precision);
        validateValues(item, request.outcome(), request.valueNum(), request.detail(), request.memo());
        Routine routine = routines.findByPetIdAndCareItemIdAndActiveTrue(pet.getId(), item.getId()).orElse(null);
        feedingOutcomes.validate(pet, item,
                routine == null ? null : routine.getGuidelineVersionId(), request.outcome());
        photoUsage.validateAttachment(userId, FilePurpose.RECORD_PHOTO, null, request.photoFileId());
        Instant now = clock.instant();
        CareRecord saved = records.saveAndFlush(CareRecord.manual(userId, pet.getId(), item.getId(),
                routine == null ? null : routine.getId(), request.clientRequestId().toString(), hash,
                occurredAt, precision, request.outcome(), request.valueNum(), json(request.detail()),
                clean(request.memo()), request.photoFileId(), now));
        RoutineUpdatedResponse routineUpdated = recalculate(userId, routine, now);
        Map<String, Object> props = new HashMap<>();
        props.put("item_code", item.getCode());
        // 날짜가 달라도 짧은 시차는 정상 입력으로 보고, 실제 한 시간을 넘긴 경우만 표시한다.
        props.put("backdated", Duration.between(occurredAt, now).compareTo(Duration.ofHours(1)) > 0);
        // 측정값 생략과 실제 0ms를 구분하고, 업무 저장 성공 후 같은 트랜잭션에서만 이벤트를 남긴다.
        props.put("duration_ms", request.eventDurationMs());
        serverEvents.record(EventType.RECORD_CREATED_MANUAL, userId, now, props);
        return new RecordMutationResponse(toRecord(saved), routineUpdated);
    }

    @Transactional(readOnly = true)
    public RecordDetailResponse get(Long userId, Long recordId) {
        CareRecord record = ownedRecord(userId, recordId);
        photoUsage.requireActiveUser(userId);
        if (pets.findOwnedById(record.getPetId(), userId).isEmpty()) throw error(RecordErrorCode.RECORD_NOT_FOUND);
        if (record.getDeletedAt() != null)
            throw error(RecordErrorCode.RECORD_NOT_FOUND);
        List<RevisionResponse> history = revisions.findAllByCareRecordIdOrderByIdAsc(recordId).stream()
                .map(this::toRevision).toList();
        return new RecordDetailResponse(toRecord(record), history);
    }

    @Transactional
    public RecordMutationResponse update(Long userId, Long recordId, UpdateRecordRequest request) {
        if (request.hasNotEditableFields()) throw error(RecordErrorCode.FIELD_NOT_EDITABLE);
        CareRecord record = ownedRecordForUpdate(userId, recordId);
        if (record.getDeletedAt() != null) throw error(RecordErrorCode.RECORD_DELETED);
        if (record.getRevisionNo() != request.getRevisionNo()) throw error(RecordErrorCode.RECORD_CONFLICT);
        CareItem item = items.findById(record.getCareItemId()).orElseThrow(() -> error(RecordErrorCode.CARE_ITEM_INVALID));
        TimePrecision precision = request.has("timePrecision") ? request.getTimePrecision() : record.getTimePrecision();
        if (precision == null) precision = TimePrecision.EXACT;
        OffsetDateTime requestedTime = request.has("occurredAt") ? request.getOccurredAt() : atKst(record.getOccurredAt());
        if (requestedTime == null) throw error(AuthErrorCode.VALIDATION_FAILED);
        Instant occurredAt = normalize(requestedTime, precision);
        FeedingOutcome outcome = request.has("outcome") ? request.getOutcome() : record.getOutcome();
        BigDecimal value = request.has("valueNum") ? request.getValueNum() : record.getValueNum();
        JsonNode detail = request.has("detail") ? request.getDetail() : parse(record.getDetailJson());
        String memo = request.has("memo") ? clean(request.getMemo()) : record.getMemo();
        Long previousPhotoId = record.getPhotoFileId();
        Long photoId = request.has("photoFileId") ? request.getPhotoFileId() : previousPhotoId;
        validateOccurredAt(occurredAt, precision); validateValues(item, outcome, value, detail, memo);
        if (request.has("outcome")) feedingOutcomes.validate(
                pets.findById(record.getPetId()).orElseThrow(() -> error(RecordErrorCode.RECORD_NOT_FOUND)),
                item, record.getGuidelineVersionId(), outcome);
        photoUsage.validateAttachment(userId, FilePurpose.RECORD_PHOTO, previousPhotoId, photoId);

        ObjectNode before = snapshot(record);
        boolean firstResult = record.getOutcome() == null && outcome != null;
        Instant now = clock.instant();
        record.edit(occurredAt, precision, outcome, value, json(detail), memo, photoId, now);
        if (record.getActionDate() != null && records.existsByRoutineIdAndActionDateAndDeletedAtIsNullAndIdNot(
                record.getRoutineId(), record.getActionDate(), record.getId()))
            throw error(RecordErrorCode.RECORD_CONFLICT);
        records.saveAndFlush(record);
        ObjectNode after = snapshot(record);
        List<String> changed = changed(before, after);
        saveRevision(record.getId(), firstResult ? RevisionChangeType.RESULT_ADDED : RevisionChangeType.EDIT,
                json(objectMapper.valueToTree(changed)), before, after, now);
        if (previousPhotoId != null && !Objects.equals(previousPhotoId, photoId)) {
            fileCleanup.registerReleasedFiles(List.of(previousPhotoId));
        }
        Routine routine = record.getRoutineId() == null ? null : routines.findById(record.getRoutineId()).orElse(null);
        RoutineUpdatedResponse routineUpdated = recalculate(userId, routine, now);
        serverEvents.record(EventType.RECORD_CHANGED, userId, now, Map.of("change_type", "edit"));
        return new RecordMutationResponse(toRecord(record), routineUpdated);
    }

    @Transactional
    public DeleteRecordResponse delete(Long userId, Long recordId) {
        CareRecord record = ownedRecordForUpdate(userId, recordId);
        Routine routine = record.getRoutineId() == null ? null : routines.findById(record.getRoutineId()).orElse(null);
        if (record.getDeletedAt() != null) {
            return new DeleteRecordResponse(record.getId(), atKst(record.getDeletedAt()),
                    atKst(record.getDeletedAt().plus(CareRecord.RESTORE_WINDOW)), currentRoutine(routine));
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        ObjectNode before = snapshot(record);
        record.delete(now); records.saveAndFlush(record); ObjectNode after = snapshot(record);
        if (record.getPhotoFileId() != null) {
            fileCleanup.registerReleasedFiles(List.of(record.getPhotoFileId()));
        }
        saveRevision(record.getId(), RevisionChangeType.DELETE, "[\"deletedAt\"]", before, after, now);
        RoutineUpdatedResponse updated = recalculate(userId, routine, now);
        serverEvents.record(EventType.RECORD_CHANGED, userId, now, Map.of("change_type", "delete"));
        return new DeleteRecordResponse(record.getId(), atKst(now), atKst(now.plus(CareRecord.RESTORE_WINDOW)), updated);
    }

    @Transactional
    public RecordMutationResponse restore(Long userId, Long recordId) {
        CareRecord record = ownedRecordForUpdate(userId, recordId);
        if (record.getDeletedAt() == null) throw error(RecordErrorCode.RECORD_NOT_DELETED);
        Instant now = clock.instant();
        if (!now.isBefore(record.getDeletedAt().plus(CareRecord.RESTORE_WINDOW))) throw error(RecordErrorCode.RESTORE_WINDOW_EXPIRED);
        Pet pet = ownedPetForUpdate(userId, record.getPetId());
        if (pet.getStatus() != PetStatus.ACTIVE) throw error(RecordErrorCode.PET_NOT_ACTIVE);
        if (record.getActionDate() != null && records.existsByRoutineIdAndActionDateAndDeletedAtIsNullAndIdNot(
                record.getRoutineId(), record.getActionDate(), record.getId()))
            throw error(RecordErrorCode.RECORD_CONFLICT);
        photoUsage.validateRestore(userId, record.getPhotoFileId());
        ObjectNode before = snapshot(record); record.restore(now);
        try {
            records.saveAndFlush(record);
        } catch (DataIntegrityViolationException exception) {
            if (record.getActionDate() != null) throw error(RecordErrorCode.RECORD_CONFLICT);
            throw exception;
        }
        ObjectNode after = snapshot(record);
        saveRevision(record.getId(), RevisionChangeType.RESTORE, "[\"deletedAt\"]", before, after, now);
        Routine routine = record.getRoutineId() == null ? null : routines.findById(record.getRoutineId()).orElse(null);
        RoutineUpdatedResponse updated = recalculate(userId, routine, now);
        serverEvents.record(EventType.RECORD_CHANGED, userId, now, Map.of("change_type", "restore"));
        return new RecordMutationResponse(toRecord(record), updated);
    }

    @Transactional(readOnly = true)
    public RecordListResponse list(Long userId, Long petId, String itemCodes, RecordType recordType,
            LocalDate from, LocalDate to, String cursor, int size) {
        photoUsage.requireActiveUser(userId);
        if (size < 1 || size > 50) throw error(AuthErrorCode.VALIDATION_FAILED);
        if (from != null && to != null && (from.isAfter(to) || ChronoUnit.DAYS.between(from, to) > 365))
            throw error(AuthErrorCode.VALIDATION_FAILED);
        Pet requestedPet = petId == null ? null : ownedPet(userId, petId);
        List<Long> activePetIds = requestedPet == null ? pets.findActiveIdsByUserId(userId) : List.of(petId);
        List<Long> itemIds = resolveItemIds(itemCodes, true);
        Cursor decoded = cursor == null || cursor.isBlank() ? null : decodeCursor(cursor);
        final List<Long> filterItemIds = itemIds;
        Specification<CareRecord> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("userId"), userId));
            predicates.add(petId == null ? root.get("petId").in(activePetIds)
                    : cb.equal(root.get("petId"), petId));
            if (!filterItemIds.isEmpty()) predicates.add(root.get("careItemId").in(filterItemIds));
            if (recordType != null) predicates.add(cb.equal(root.get("recordType"), recordType));
            if (from != null) predicates.add(cb.greaterThanOrEqualTo(root.get("occurredAt"), from.atStartOfDay(KST).toInstant()));
            if (to != null) predicates.add(cb.lessThan(root.get("occurredAt"), to.plusDays(1).atStartOfDay(KST).toInstant()));
            predicates.add(cb.isNull(root.get("deletedAt")));
            if (decoded != null) predicates.add(cb.or(
                    cb.lessThan(root.get("occurredAt"), decoded.occurredAt()),
                    cb.and(cb.equal(root.get("occurredAt"), decoded.occurredAt()), cb.lessThan(root.get("id"), decoded.id()))));
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        Slice<CareRecord> slice = records.findBy(spec, query -> query.slice(PageRequest.of(0, size,
                Sort.by(Sort.Order.desc("occurredAt"), Sort.Order.desc("id")))));
        List<CareRecord> page = slice.getContent();
        String next = slice.hasNext() ? encodeCursor(page.getLast()) : null;
        LastFeedingResponse lastFeeding = null;
        if (petId != null && decoded == null) {
            CareItem feeding = items.findByCodeAndActiveTrue("FEEDING").orElse(null);
            if (feeding != null) lastFeeding = records
                    .findFirstByUserIdAndPetIdAndCareItemIdAndDeletedAtIsNullOrderByOccurredAtDescIdDesc(userId, petId, feeding.getId())
                    .map(r -> new LastFeedingResponse(petId, r.getId(), atKst(r.getOccurredAt()), r.getOutcome())).orElse(null);
        }
        Map<Long, Pet> petsById = requestedPet == null ? pets.findAllById(page.stream()
                        .map(CareRecord::getPetId).distinct().toList()).stream()
                .collect(Collectors.toMap(Pet::getId, Function.identity())) : Map.of(petId, requestedPet);
        Map<Long, CareItem> itemsById = items.findAllById(page.stream().map(CareRecord::getCareItemId)
                        .distinct().toList()).stream()
                .collect(Collectors.toMap(CareItem::getId, Function.identity()));
        Map<Long, File> photoFiles = firstPhotoFiles(page);
        return new RecordListResponse(page.stream().map(record -> toListItem(record, petsById.get(record.getPetId()),
                itemsById.get(record.getCareItemId()), photoFiles)).toList(), next, lastFeeding);
    }

    private static final String HANDOVER_ALBUM_KIND = "HANDOVER";
    private static final String HANDOVER_ALBUM_LABEL = "인계받은 사진";
    private static final Comparator<AlbumEntry> ALBUM_ORDER =
            Comparator.comparing(AlbumEntry::occurredAt).thenComparing(AlbumEntry::id).reversed();

    @Transactional(readOnly = true)
    public PetPhotosResponse.Summary photosSummary(Long userId, Long petId) {
        photoUsage.requireActiveUser(userId);
        ownedPet(userId, petId);
        List<File> imported = files.findAlbumFiles(userId, petId);
        var kinds = new ArrayList<>(records.countAlbumKinds(userId, petId, true, List.of(0L)).stream()
                .map(row -> new PetPhotosResponse.Kind(row.getKind(), row.getLabel(), row.getPhotoCount(), row.getPhotoCount()))
                .toList());
        if (!imported.isEmpty()) {
            kinds.add(new PetPhotosResponse.Kind(HANDOVER_ALBUM_KIND, HANDOVER_ALBUM_LABEL, imported.size(), imported.size()));
            kinds.sort(Comparator.comparingLong(PetPhotosResponse.Kind::photoCount).reversed()
                    .thenComparing(PetPhotosResponse.Kind::kind));
        }
        long total = kinds.stream().mapToLong(PetPhotosResponse.Kind::photoCount).sum();
        var entries = records.findAlbumPhotos(userId, petId, true, List.of(0L), null, null, false,
                PageRequest.of(0, 5)).stream().map(AlbumEntry::record);
        var recent = java.util.stream.Stream.concat(entries, imported.stream().map(AlbumEntry::handover))
                .sorted(ALBUM_ORDER).limit(5).map(row -> {
                    var photo = photo(row.photoId(), row.storageKey());
                    return new PetPhotosResponse.Recent(photo.fileId(), photo.url(), row.id());
                }).toList();
        return new PetPhotosResponse.Summary(total, total, recent, kinds);
    }

    @Transactional(readOnly = true)
    public PetPhotosResponse photos(Long userId, Long petId, String kind, String cursor, int size, Long startItemId) {
        if (size < 1 || size > 50 || (startItemId != null
                && (startItemId == 0 || (cursor != null && !cursor.isBlank())))) {
            throw error(AuthErrorCode.VALIDATION_FAILED);
        }
        photoUsage.requireActiveUser(userId);
        ownedPet(userId, petId);
        boolean allKinds = kind == null || kind.isBlank();
        List<String> kinds = allKinds ? List.of() : Arrays.stream(kind.split(",")).map(String::trim)
                .filter(code -> !code.isEmpty()).map(code -> code.toUpperCase(Locale.ROOT)).distinct().toList();
        if (!allKinds && kinds.isEmpty()) throw error(AuthErrorCode.VALIDATION_FAILED);
        List<String> recordKinds = kinds.stream().filter(code -> !HANDOVER_ALBUM_KIND.equals(code)).toList();
        List<Long> itemIds = recordKinds.isEmpty() ? List.of(0L) : resolveItemIds(String.join(",", recordKinds), false);
        boolean includeRecords = allKinds || !recordKinds.isEmpty();
        boolean includeImported = allKinds || kinds.contains(HANDOVER_ALBUM_KIND);
        var imported = includeImported ? files.findAlbumFiles(userId, petId).stream().map(AlbumEntry::handover).toList()
                : List.<AlbumEntry>of();
        Cursor boundary = cursor == null || cursor.isBlank() ? null : decodeCursor(cursor);
        if (startItemId != null) {
            if (startItemId < 0) {
                var anchor = imported.stream().filter(row -> row.id().equals(startItemId)).findFirst()
                        .orElseThrow(() -> error(RecordErrorCode.RECORD_NOT_FOUND));
                boundary = new Cursor(anchor.occurredAt(), anchor.id());
            } else {
                if (!includeRecords) throw error(RecordErrorCode.RECORD_NOT_FOUND);
                CareRecord anchor = records.findAlbumAnchor(userId, petId, allKinds, itemIds, startItemId)
                        .orElseThrow(() -> error(RecordErrorCode.RECORD_NOT_FOUND));
                boundary = new Cursor(anchor.getOccurredAt(), anchor.getId());
            }
        }
        if (boundary != null && boundary.id() == 0) throw error(AuthErrorCode.VALIDATION_FAILED);
        var found = new ArrayList<AlbumEntry>();
        if (includeRecords) {
            records.findAlbumPhotos(userId, petId, allKinds, itemIds,
                    boundary == null ? null : boundary.occurredAt(), boundary == null ? null : boundary.id(),
                    startItemId != null, PageRequest.of(0, size + 1))
                    .stream().map(AlbumEntry::record).forEach(found::add);
        }
        for (AlbumEntry entry : imported) {
            if (boundary == null || entry.occurredAt().isBefore(boundary.occurredAt())
                    || (entry.occurredAt().equals(boundary.occurredAt())
                    && (entry.id() < boundary.id() || (startItemId != null && entry.id().longValue() == boundary.id())))) {
                found.add(entry);
            }
        }
        found.sort(ALBUM_ORDER);
        boolean hasNext = found.size() > size;
        var page = hasNext ? found.subList(0, size) : found;
        var result = page.stream().map(entry -> {
            var signed = photo(entry.photoId(), entry.storageKey());
            var photo = new PetPhotosResponse.Photo(signed.fileId(), signed.url(),
                    knownDimension(entry.width()), knownDimension(entry.height()), 0);
            boolean isRecord = entry.id() > 0;
            return new PetPhotosResponse.Item(isRecord ? PetPhotosResponse.ItemType.RECORD : PetPhotosResponse.ItemType.HANDOVER,
                    isRecord ? entry.id() : null, atKst(entry.occurredAt()), entry.kind(), entry.label(),
                    entry.memo(), List.of(photo), isRecord ? null : entry.id());
        }).toList();
        String next = hasNext ? encodeCursor(page.getLast().occurredAt(), page.getLast().id()) : null;
        return new PetPhotosResponse(result, next);
    }

    private record AlbumEntry(Long id, Instant occurredAt, String kind, String label, String memo,
            Long photoId, String storageKey, Integer width, Integer height) {
        static AlbumEntry record(CareRecordJpaRepository.AlbumPhoto row) {
            var record = row.getRecord();
            var item = row.getItem();
            return new AlbumEntry(record.getId(), record.getOccurredAt(), item.getCode(), item.getName(), record.getMemo(),
                    record.getPhotoFileId(), row.getStorageKey(), row.getWidth(), row.getHeight());
        }

        static AlbumEntry handover(File file) {
            return new AlbumEntry(-file.getId(), file.getAlbumDate(), HANDOVER_ALBUM_KIND, HANDOVER_ALBUM_LABEL,
                    null, file.getId(), file.getStorageKey(), file.getWidth(), file.getHeight());
        }
    }

    private Integer knownDimension(Integer value) {
        return value != null && value > 0 ? value : null;
    }

    private List<Long> resolveItemIds(String itemCodes, boolean activeOnly) {
        List<Long> itemIds = List.of();
        if (itemCodes != null && !itemCodes.isBlank()) {
            itemIds = Arrays.stream(itemCodes.split(",")).map(String::trim).filter(s -> !s.isEmpty())
                    .map(code -> code.toUpperCase(Locale.ROOT))
                    .map(code -> activeOnly ? items.findByCodeAndActiveTrue(code) : items.findByCode(code))
                    .map(item -> item.orElseThrow(() -> error(AuthErrorCode.VALIDATION_FAILED)))
                    .map(CareItem::getId).distinct().toList();
            if (itemIds.isEmpty()) throw error(AuthErrorCode.VALIDATION_FAILED);
        }
        return itemIds;
    }

    private Pet ownedPet(Long userId, Long petId) {
        return pets.findOwnedById(petId, userId).orElseThrow(() -> error(PetErrorCode.PET_NOT_FOUND));
    }
    private Pet ownedPetForUpdate(Long userId, Long petId) {
        return pets.findActiveOwnedByIdForUpdate(petId, userId)
                .orElseThrow(() -> error(PetErrorCode.PET_NOT_FOUND));
    }
    private CareRecord ownedRecordForUpdate(Long userId, Long recordId) {
        photoUsage.lockOwner(userId, RecordErrorCode.RECORD_NOT_FOUND);
        Long petId = records.findPetIdByIdAndUserId(recordId, userId)
                .orElseThrow(() -> error(RecordErrorCode.RECORD_NOT_FOUND));
        if (pets.findActiveOwnedByIdForUpdate(petId, userId).isEmpty()) throw error(RecordErrorCode.RECORD_NOT_FOUND);
        // 잠금 뒤 최신 정정 번호와 삭제 상태를 확인해 동시 재시도를 중복 기록하지 않는다.
        return records.findOwnedForUpdate(recordId, userId)
                .orElseThrow(() -> error(RecordErrorCode.RECORD_NOT_FOUND));
    }
    private CareRecord ownedRecord(Long userId, Long recordId) {
        return records.findByIdAndUserId(recordId, userId).orElseThrow(() -> error(RecordErrorCode.RECORD_NOT_FOUND));
    }
    private CareItem item(String code) {
        if (code == null) throw error(RecordErrorCode.CARE_ITEM_INVALID);
        return items.findByCodeAndActiveTrue(code.trim().toUpperCase(Locale.ROOT))
                .orElseThrow(() -> error(RecordErrorCode.CARE_ITEM_INVALID));
    }
    private void validateOccurredAt(Instant occurredAt, TimePrecision precision) {
        if (occurredAt.isBefore(MIN_OCCURRED_AT)) throw error(RecordErrorCode.OCCURRED_AT_TOO_OLD);
        if (precision == TimePrecision.DATE_ONLY) {
            if (occurredAt.atZone(KST).toLocalDate().isAfter(LocalDate.now(clock.withZone(KST))))
                throw error(RecordErrorCode.OCCURRED_AT_IN_FUTURE);
        } else if (occurredAt.isAfter(clock.instant().plus(Duration.ofMinutes(5)))) {
            throw error(RecordErrorCode.OCCURRED_AT_IN_FUTURE);
        }
    }
    private Instant normalize(OffsetDateTime value, TimePrecision precision) {
        if (precision == TimePrecision.DATE_ONLY) return value.atZoneSameInstant(KST).toLocalDate().atTime(12, 0).atZone(KST).toInstant();
        return value.toInstant();
    }
    private void validateValues(CareItem item, FeedingOutcome outcome, BigDecimal value, JsonNode detail, String memo) {
        if (outcome != null && !item.isOutcomeAllowed()) throw error(RecordErrorCode.OUTCOME_NOT_ALLOWED);
        if (item.getInputType() == CareItemInputType.NUMBER) {
            if (value == null) throw error(RecordErrorCode.VALUE_REQUIRED);
            if ((item.getMinValue() != null && value.compareTo(item.getMinValue()) < 0)
                    || (item.getMaxValue() != null && value.compareTo(item.getMaxValue()) > 0))
                throw error(RecordErrorCode.VALUE_OUT_OF_RANGE);
        } else if (value != null) throw error(RecordErrorCode.VALUE_OUT_OF_RANGE);
        if (item.getInputType() == CareItemInputType.MEMO && (memo == null || memo.isBlank()))
            throw error(RecordErrorCode.MEMO_REQUIRED);
        if ("SHED".equals(item.getCode()) && detail != null && !detail.isNull()) {
            String stage = detail.path("stage").asText();
            if (!Set.of("STARTED", "FINISHED", "NOT_SURE").contains(stage)
                    || !detail.has("observedDirectly") || !detail.get("observedDirectly").isBoolean())
                throw error(RecordErrorCode.CARE_ITEM_INVALID);
        }
        if (containsContact(memo) || containsContact(detail == null ? null : detail.toString()))
            throw error(RecordErrorCode.MEMO_CONTACT_NOT_ALLOWED);
    }
    public static boolean containsContact(String value) { return value != null && CONTACT.matcher(value).find(); }
    private RoutineUpdatedResponse recalculate(Long userId, Routine routine, Instant now) {
        if (routine == null) return null;
        CareRecord latest = records.findFirstByUserIdAndRoutineIdAndDeletedAtIsNullOrderByOccurredAtDescIdDesc(
                userId, routine.getId()).orElse(null);
        Instant next = latest == null ? baseDueAt(routine)
                : routine.getIntervalDays() == null ? null
                : dueDates.nextDueAfterCompletion(dueDates.toServiceDate(latest.getOccurredAt()), routine.getIntervalDays());
        LocalDate lastDoneOn = records
                .findFirstByUserIdAndRoutineIdAndRecordTypeAndDeletedAtIsNullOrderByOccurredAtDescIdDesc(
                        userId, routine.getId(), RecordType.DONE)
                .map(CareRecord::getOccurredAt).map(dueDates::toServiceDate).orElse(null);
        routine.recalculateAfterRecordChange(lastDoneOn, next, now); routines.save(routine);
        return new RoutineUpdatedResponse(routine.getId(), atKst(next));
    }
    // 남은 기록이 없으면 첫 기록 전 예정일(시작일)로 되돌린다. 시작일은 루틴 생성·수정·초기화 때 첫 예정일과 같게 저장된다.
    private Instant baseDueAt(Routine routine) {
        return routine.isActive() && routine.getStartDate() != null
                ? dueDates.toDateOnlyInstant(routine.getStartDate()) : null;
    }
    private RoutineUpdatedResponse currentRoutine(Routine routine) {
        return routine == null ? null : new RoutineUpdatedResponse(routine.getId(), atKst(routine.getNextDueAt()));
    }

    private RecordResponse toRecord(CareRecord record) {
        Pet pet = pets.findById(record.getPetId()).orElseThrow(() -> error(RecordErrorCode.RECORD_NOT_FOUND));
        CareItem item = items.findById(record.getCareItemId()).orElseThrow(() -> error(RecordErrorCode.CARE_ITEM_INVALID));
        PhotoResponse photo = currentPhoto(record);
        return new RecordResponse(record.getId(), record.getPetId(), pet.getName(), record.getRoutineId(),
                item.getCode(), item.getName(), record.getRecordType(), record.getSource(), atKst(record.getOccurredAt()),
                record.getTimePrecision(), atKst(record.getCreatedAt()), atKst(record.getUpdatedAt()), record.getOutcome(),
                record.getValueNum(), item.getUnit(), parse(record.getDetailJson()), record.getMemo(),
                record.getSkipReasonCode(), photo,
                record.getStandardVersionLabel(), record.getRevisionNo(), atKst(record.getDeletedAt()),
                record.getDeletedAt() == null ? null : atKst(record.getDeletedAt().plus(CareRecord.RESTORE_WINDOW)));
    }

    public Map<Long, File> firstPhotoFiles(Collection<CareRecord> records) {
        return files.findAllById(records.stream().filter(record -> record.getDeletedAt() == null)
                        .map(CareRecord::getPhotoFileId).filter(Objects::nonNull).distinct().toList()).stream()
                .collect(Collectors.toMap(File::getId, Function.identity()));
    }

    public FirstPhotoResponse firstPhoto(CareRecord record, Map<Long, File> photoFiles) {
        Long fileId = record.getPhotoFileId();
        PhotoResponse photo = currentPhoto(record, fileId == null ? null : photoFiles.get(fileId));
        return photo == null ? null : new FirstPhotoResponse(photo.fileId(), photo.url());
    }

    private PhotoResponse currentPhoto(CareRecord record) {
        File file = record.getDeletedAt() == null && record.getPhotoFileId() != null
                ? files.findById(record.getPhotoFileId()).orElse(null) : null;
        return currentPhoto(record, file);
    }

    private PhotoResponse currentPhoto(CareRecord record, File file) {
        if (record.getDeletedAt() == null && file != null && file.getStatus() != FileStatus.DELETED
                && file.getPurpose() == FilePurpose.RECORD_PHOTO && file.getOwnerId().equals(record.getUserId())) {
            return photo(file.getId(), file.getStorageKey());
        }
        return null;
    }

    private PhotoResponse photo(Long fileId, String storageKey) {
        return new PhotoResponse(fileId, storage.createDownloadUrl(storageKey, RECORD_PHOTO_URL_VALIDITY));
    }

    private RecordListItemResponse toListItem(CareRecord record, Pet pet, CareItem item, Map<Long, File> photoFiles) {
        if (pet == null) throw error(RecordErrorCode.RECORD_NOT_FOUND);
        if (item == null) throw error(RecordErrorCode.CARE_ITEM_INVALID);
        String preview = preview(record.getMemo(), 40);
        FirstPhotoResponse firstPhoto = firstPhoto(record, photoFiles);
        return new RecordListItemResponse(record.getId(), record.getPetId(), pet.getName(), item.getCode(), item.getName(),
                record.getRecordType(), atKst(record.getOccurredAt()), record.getTimePrecision(), atKst(record.getCreatedAt()),
                record.getOutcome(), false, record.getValueNum(), item.getUnit(), summary(record, item), preview,
                record.getSkipReasonCode(), record.getPhotoFileId() != null, record.getRevisionNo() > 1,
                record.getSource(), atKst(record.getDeletedAt()), firstPhoto, firstPhoto == null ? 0 : 1);
    }
    private String summary(CareRecord record, CareItem item) {
        if (record.getOutcome() != null) return switch (record.getOutcome()) {
            case ATE_ALL -> "모두 먹음"; case ATE_PART -> "일부 먹음";
            case REFUSED -> "먹지 않음"; case NOT_OBSERVED -> "관찰 못함";
            case EATING_TRACE_FOUND -> "먹은 흔적 있음";
            case EATING_TRACE_NOT_FOUND -> "먹은 흔적 없음";
        };
        if (record.getValueNum() != null) return record.getValueNum().stripTrailingZeros().toPlainString()
                + (item.getUnit() == null ? "" : item.getUnit());
        JsonNode detail = parse(record.getDetailJson());
        if (detail != null && detail.hasNonNull("stage")) return detail.get("stage").asText();
        return record.getMemo() == null ? "" : preview(record.getMemo(), 40);
    }
    private String preview(String value, int maxCodePoints) {
        if (value == null) return null;
        int count = value.codePointCount(0, value.length());
        return count <= maxCodePoints ? value : value.substring(0, value.offsetByCodePoints(0, maxCodePoints));
    }
    private RevisionResponse toRevision(CareRecordRevision revision) {
        List<String> fields;
        try { fields = objectMapper.readerForListOf(String.class).readValue(revision.getChangedFieldsJson()); }
        catch (JsonProcessingException e) { throw new IllegalStateException(e); }
        return new RevisionResponse(revision.getId(), revision.getChangeType(), fields,
                parse(revision.getBeforeJson()), parse(revision.getAfterJson()), atKst(revision.getCreatedAt()));
    }
    private void saveRevision(Long recordId, RevisionChangeType type, String fields,
            ObjectNode before, ObjectNode after, Instant now) {
        // 사진 파일의 정리 여부와 관계없이 정정 당시 사진 ID를 스냅샷과 함께 보존한다.
        JsonNode beforePhoto = before.get("photoFileId");
        JsonNode afterPhoto = after.get("photoFileId");
        revisions.save(CareRecordRevision.withPhotoReferences(recordId, type, fields,
                json(before), json(after), now,
                beforePhoto.isNull() ? null : beforePhoto.longValue(),
                afterPhoto.isNull() ? null : afterPhoto.longValue()));
    }
    private ObjectNode snapshot(CareRecord r) {
        ObjectNode node = objectMapper.createObjectNode();
        put(node, "occurredAt", atKst(r.getOccurredAt())); put(node, "timePrecision", r.getTimePrecision());
        put(node, "outcome", r.getOutcome()); put(node, "valueNum", r.getValueNum());
        node.set("detail", parse(r.getDetailJson()) == null ? objectMapper.nullNode() : parse(r.getDetailJson()));
        put(node, "memo", r.getMemo()); put(node, "photoFileId", r.getPhotoFileId());
        put(node, "deletedAt", atKst(r.getDeletedAt()));
        return node;
    }
    private void put(ObjectNode node, String name, Object value) {
        node.set(name, value == null ? objectMapper.nullNode() : objectMapper.valueToTree(value));
    }
    private List<String> changed(ObjectNode before, ObjectNode after) {
        List<String> fields = new ArrayList<>();
        after.fieldNames().forEachRemaining(name -> { if (!Objects.equals(before.get(name), after.get(name))) fields.add(name); });
        return fields;
    }
    private String clean(String value) { return value == null ? null : value.trim(); }
    private String json(JsonNode value) { if (value == null || value.isNull()) return null; return value.toString(); }
    private JsonNode parse(String value) {
        if (value == null) return null;
        try { return objectMapper.readTree(value); } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }
    private String requestHash(CreateRecordRequest request) {
        try {
            byte[] raw = MessageDigest.getInstance("SHA-256").digest(objectMapper.writeValueAsBytes(request));
            return HexFormat.of().formatHex(raw);
        } catch (Exception e) { throw new IllegalStateException(e); }
    }
    private String encodeCursor(CareRecord record) {
        return encodeCursor(record.getOccurredAt(), record.getId());
    }

    private String encodeCursor(Instant occurredAt, long id) {
        String raw = occurredAt + "|" + id;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }
    private Cursor decodeCursor(String value) {
        try {
            String raw = new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8);
            int separator = raw.lastIndexOf('|');
            return new Cursor(Instant.parse(raw.substring(0, separator)), Long.parseLong(raw.substring(separator + 1)));
        } catch (RuntimeException e) { throw error(AuthErrorCode.VALIDATION_FAILED); }
    }
    private OffsetDateTime atKst(Instant value) { return value == null ? null : value.atZone(KST).toOffsetDateTime(); }
    private BusinessException error(com.pabom.backend.global.error.BaseErrorCode code) { return new BusinessException(code); }
    private record Cursor(Instant occurredAt, long id) {}
}
