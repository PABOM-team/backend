package com.pabom.backend.pet.application.service;

import com.pabom.backend.file.application.service.FileCleanupService;
import com.pabom.backend.file.application.service.PhotoUsageService;
import com.pabom.backend.file.domain.type.FilePurpose;
import com.pabom.backend.auth.domain.error.AuthErrorCode;
import com.pabom.backend.careguideline.application.service.InitialRoutineCreationService;
import com.pabom.backend.event.application.service.ServerEventRecorder;
import com.pabom.backend.event.domain.type.EventType;
import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.handover.application.HandoverLifecycle;
import com.pabom.backend.pet.application.command.CreatePetCommand;
import com.pabom.backend.pet.application.command.UpdatePetCommand;
import com.pabom.backend.pet.application.result.PetResult;
import com.pabom.backend.pet.domain.entity.Pet;
import com.pabom.backend.pet.domain.error.PetErrorCode;
import com.pabom.backend.pet.domain.repository.PetRepository;
import com.pabom.backend.pet.domain.type.Certainty;
import com.pabom.backend.pet.domain.type.Sex;
import com.pabom.backend.record.infrastructure.persistence.CareRecordJpaRepository;
import com.pabom.backend.species.domain.entity.Morph;
import com.pabom.backend.species.domain.entity.Species;
import com.pabom.backend.species.domain.repository.SpeciesRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class PetCommandService {

    private final PetRepository petRepository;
    private final PetValidator validator;
    private final FileCleanupService fileCleanup;
    private final Clock clock;
    private final PhotoUsageService photoUsage;
    private final SpeciesRepository speciesRepository;
    private final ServerEventRecorder serverEvents;
    private final CareRecordJpaRepository careRecordRepository;
    private final InitialRoutineCreationService initialRoutineCreationService;
    private final HandoverLifecycle handoverLifecycle;

    @Transactional
    public PetResult create(Long userId, CreatePetCommand command) {
        photoUsage.lockOwner(userId);
        if (command.clientRequestId() == null) {
            throw new BusinessException(AuthErrorCode.VALIDATION_FAILED);
        }
        String requestId = command.clientRequestId().toString();
        Pet existing = petRepository.findByUserIdAndClientRequestIdForUpdate(userId, requestId).orElse(null);
        if (existing != null) {
            if (existing.getDeletedAt() != null) {
                throw new BusinessException(PetErrorCode.PET_NOT_FOUND);
            }
            return PetResult.from(existing);
        }

        validator.validateSpecies(command.speciesId());
        String name = validator.normalizeName(command.name());
        String customMorph = validator.normalizeCustomMorph(command.customMorph());
        List<Morph> morphs = validator.resolveMorphs(command.speciesId(), command.morphIds());
        validator.validateMorphCombination(morphs, customMorph);
        validator.validateHatchedAt(command.hatchedAt());
        validator.validateAdoptedAt(command.adoptedAt());
        photoUsage.validateAttachment(userId, FilePurpose.PET_PHOTO, null, command.photoFileId());

        Certainty stageCertainty = defaultCertainty(command.stageCertainty());
        validator.validateLifeStage(command.lifeStageId(), stageCertainty);
        Sex sex = command.sex() == null ? Sex.UNKNOWN : command.sex();
        Certainty sexCertainty = defaultCertainty(command.sexCertainty());
        Instant now = clock.instant();
        Pet pet = Pet.create(
                userId,
                requestId,
                command.speciesId(),
                name,
                morphs,
                customMorph,
                command.hatchedAt(),
                command.adoptedAt(),
                command.lifeStageId(),
                stageCertainty,
                sex,
                sexCertainty,
                command.photoFileId(),
                now
        );
        Pet saved = petRepository.save(pet);
        initialRoutineCreationService.createIfApplicable(saved, now);
        Map<String, Object> props = new HashMap<>();
        props.put("stage_certainty", stageCertainty.name());
        props.put("has_photo", command.photoFileId() != null);
        speciesRepository.findById(command.speciesId()).map(Species::getCode)
                .ifPresent(code -> props.put("species_code", code));
        serverEvents.record(EventType.PET_REGISTERED, userId, now, props);
        return PetResult.from(saved);
    }

    @Transactional
    public void delete(Long userId, Long petId) {
        photoUsage.lockOwner(userId);
        Pet pet = petRepository.findActiveByIdAndUserIdForUpdate(petId, userId)
                .orElseThrow(() -> new BusinessException(PetErrorCode.PET_NOT_FOUND));
        Instant now = clock.instant();
        handoverLifecycle.revokeForPet(petId, now);
        pet.delete(now);
        careRecordRepository.softDeleteActiveByPetId(petId, now);
    }

    @Transactional
    public PetResult update(Long userId, Long petId, UpdatePetCommand command) {
        photoUsage.lockOwner(userId);
        Pet pet = petRepository.findActiveByIdAndUserIdForUpdate(petId, userId)
                .orElseThrow(() -> new BusinessException(PetErrorCode.PET_NOT_FOUND));
        Long previousLifeStageId = pet.getLifeStageId();

        List<Morph> finalMorphs = pet.getMorphs();
        if (command.morphIds().present()) {
            if (command.morphIds().value() == null) {
                throw new BusinessException(PetErrorCode.MORPH_INVALID);
            }
            finalMorphs = validator.resolveMorphs(pet.getSpeciesId(), command.morphIds().value());
        }
        String finalCustomMorph = pet.getCustomMorph();
        if (command.customMorph().present()) {
            finalCustomMorph = validator.normalizeCustomMorph(command.customMorph().value());
        }
        validator.validateMorphCombination(finalMorphs, finalCustomMorph);

        Long finalLifeStageId = command.lifeStageId().present()
                ? command.lifeStageId().value()
                : pet.getLifeStageId();
        Certainty finalStageCertainty = command.stageCertainty().present()
                ? requireValue(command.stageCertainty().value())
                : pet.getStageCertainty();
        validator.validateLifeStage(finalLifeStageId, finalStageCertainty);

        Instant now = clock.instant();
        if (command.name().present()) {
            pet.updateName(validator.normalizeName(command.name().value()), now);
        }
        if (command.morphIds().present()) {
            pet.updateMorphs(finalMorphs, now);
        }
        if (command.customMorph().present()) {
            pet.updateCustomMorph(finalCustomMorph, now);
        }
        if (command.hatchedAt().present()) {
            validator.validateHatchedAt(command.hatchedAt().value());
            pet.updateHatchedAt(command.hatchedAt().value(), now);
        }
        if (command.adoptedAt().present()) {
            validator.validateAdoptedAt(command.adoptedAt().value());
            pet.updateAdoptedAt(command.adoptedAt().value(), now);
        }
        if (command.lifeStageId().present()) {
            pet.updateLifeStage(command.lifeStageId().value(), now);
        }
        if (command.stageCertainty().present()) {
            pet.updateStageCertainty(finalStageCertainty, now);
        }
        if (command.sex().present()) {
            pet.updateSex(requireValue(command.sex().value()), now);
        }
        if (command.sexCertainty().present()) {
            pet.updateSexCertainty(requireValue(command.sexCertainty().value()), now);
        }
        Long previousPhotoId = pet.getPhotoFileId();
        if (command.photoFileId().present()) {
            Long nextPhotoId = command.photoFileId().value();
            photoUsage.validateAttachment(userId, FilePurpose.PET_PHOTO, previousPhotoId, nextPhotoId);
            pet.updatePhotoFileId(nextPhotoId, now);
        }
        Pet saved = petRepository.save(pet);
        if (previousPhotoId != null && !Objects.equals(previousPhotoId, saved.getPhotoFileId())) {
            fileCleanup.registerReleasedFiles(List.of(previousPhotoId));
        }
        if (!Objects.equals(previousLifeStageId, saved.getLifeStageId())) {
            initialRoutineCreationService.synchronizeForLifeStageChange(saved, now);
        }
        return PetResult.from(saved);
    }

    private Certainty defaultCertainty(Certainty certainty) {
        return certainty == null ? Certainty.UNKNOWN : certainty;
    }

    private <T> T requireValue(T value) {
        if (value == null) {
            throw new BusinessException(AuthErrorCode.VALIDATION_FAILED);
        }
        return value;
    }
}
