package com.pabom.backend.record.domain.entity;

import com.pabom.backend.record.domain.type.CycleSource;
import com.pabom.backend.record.domain.type.RoutineModificationReason;
import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name = "routines")
public class Routine {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(name = "pet_id", nullable = false) private Long petId;
    @Column(name = "care_item_id", nullable = false) private Long careItemId;
    @Column(nullable = false) private boolean active;
    @Column(name = "interval_days") private Integer intervalDays;
    @Column(name = "next_due_at") private Instant nextDueAt;
    @Column(name = "last_done_on") private LocalDate lastDoneOn;
    @Column(name = "postponed_base_due") private LocalDate postponedBaseDue;
    @Column(name = "postponed_at") private Instant postponedAt;
    @Column(name = "start_date") private LocalDate startDate;
    @Column(name = "start_date_custom", nullable = false) private boolean startDateCustom;
    @Column(name = "guideline_version_id") private Long guidelineVersionId;
    @Enumerated(EnumType.STRING) @Column(name = "cycle_source", length = 20)
    private CycleSource cycleSource;
    @Enumerated(EnumType.STRING) @Column(name = "modification_reason", length = 30)
    private RoutineModificationReason modificationReason;
    @Column(name = "modification_reason_note", length = 100) private String modificationReasonNote;
    @Column(name = "user_modified_at") private Instant userModifiedAt;
    @Column(name = "food_name", length = 20) private String foodName;
    @Column(name = "updated_at", nullable = false) private Instant updatedAt;

    protected Routine() {}
    public static Routine active(Long petId, Long careItemId, Integer intervalDays, Instant now) {
        Routine routine = new Routine(); routine.petId = petId; routine.careItemId = careItemId;
        routine.active = true; routine.intervalDays = intervalDays; routine.updatedAt = now; return routine;
    }
    public static Routine guideline(Long petId, Long careItemId, int intervalDays, boolean active,
            Long guidelineVersionId, LocalDate startDate, Instant nextDueAt, Instant now) {
        Routine routine = new Routine();
        routine.petId = petId;
        routine.careItemId = careItemId;
        routine.intervalDays = intervalDays;
        routine.active = active;
        routine.guidelineVersionId = guidelineVersionId;
        routine.cycleSource = CycleSource.GUIDELINE;
        routine.startDate = startDate;
        routine.nextDueAt = nextDueAt;
        routine.updatedAt = now;
        return routine;
    }
    public static Routine handover(Long petId, Long careItemId, Integer intervalDays, boolean enabled,
            Long guidelineVersionId, String foodName, LocalDate startDate, Instant dueAt, Instant now) {
        Routine routine = active(petId, careItemId, intervalDays, now);
        routine.active = enabled;
        routine.guidelineVersionId = guidelineVersionId;
        routine.cycleSource = CycleSource.HANDOVER;
        routine.foodName = foodName;
        routine.startDate = startDate;
        routine.nextDueAt = dueAt;
        return routine;
    }

    public void updateNextDueAt(Instant nextDueAt, Instant now) { this.nextDueAt = nextDueAt; this.updatedAt = now; }
    public void finishOccurrence(LocalDate actionDate, boolean done, Instant nextDueAt, Instant now) {
        if (done) this.lastDoneOn = actionDate;
        this.nextDueAt = nextDueAt;
        this.postponedBaseDue = null;
        this.postponedAt = null;
        this.updatedAt = now;
    }
    public void postpone(LocalDate baseDue, Instant nextDueAt, Instant now) {
        if (this.postponedBaseDue == null) this.postponedBaseDue = baseDue;
        this.nextDueAt = nextDueAt;
        this.postponedAt = now;
        this.updatedAt = now;
    }
    public void cancelPostponement(Instant restoredDueAt, Instant now) {
        this.nextDueAt = restoredDueAt;
        this.postponedBaseDue = null;
        this.postponedAt = null;
        this.updatedAt = now;
    }
    public void recalculateAfterRecordChange(LocalDate lastDoneOn, Instant nextDueAt, Instant now) {
        this.lastDoneOn = lastDoneOn;
        this.nextDueAt = nextDueAt;
        this.postponedBaseDue = null;
        this.postponedAt = null;
        this.updatedAt = now;
    }
    public void customize(Integer intervalDays, Boolean active, LocalDate startDate,
            boolean startDateCustom, Instant nextDueAt, boolean cycleCustomized,
            RoutineModificationReason reason, String reasonNote, Instant now) {
        if (intervalDays != null) this.intervalDays = intervalDays;
        if (active != null) this.active = active;
        this.startDate = startDate;
        this.startDateCustom = startDateCustom;
        this.nextDueAt = nextDueAt;
        if (cycleCustomized) this.cycleSource = CycleSource.USER_CUSTOM;
        this.modificationReason = reason;
        this.modificationReasonNote = reasonNote;
        this.userModifiedAt = now;
        this.updatedAt = now;
    }
    public void resetToGuideline(int intervalDays, boolean active, Long guidelineVersionId,
            LocalDate startDate, Instant nextDueAt, Instant now) {
        this.intervalDays = intervalDays;
        this.active = active;
        this.guidelineVersionId = guidelineVersionId;
        this.cycleSource = CycleSource.GUIDELINE;
        this.startDate = startDate;
        this.startDateCustom = false;
        this.nextDueAt = nextDueAt;
        this.postponedBaseDue = null;
        this.postponedAt = null;
        this.modificationReason = null;
        this.modificationReasonNote = null;
        this.userModifiedAt = null;
        this.foodName = null;
        this.updatedAt = now;
    }
    public void synchronizeGuideline(int intervalDays, Long guidelineVersionId,
            LocalDate startDate, Instant nextDueAt, Instant now) {
        this.intervalDays = intervalDays;
        this.guidelineVersionId = guidelineVersionId;
        this.startDate = startDate;
        this.nextDueAt = nextDueAt;
        this.updatedAt = now;
    }
    public void synchronizeGuidelineVersion(Long guidelineVersionId, Instant now) {
        this.guidelineVersionId = guidelineVersionId;
        this.updatedAt = now;
    }
    public void updateFoodName(String foodName) { this.foodName = foodName; }
    public Long getId() { return id; }
    public Long getPetId() { return petId; }
    public Long getCareItemId() { return careItemId; }
    public boolean isActive() { return active; }
    public Integer getIntervalDays() { return intervalDays; }
    public Instant getNextDueAt() { return nextDueAt; }
    public LocalDate getLastDoneOn() { return lastDoneOn; }
    public LocalDate getPostponedBaseDue() { return postponedBaseDue; }
    public Instant getPostponedAt() { return postponedAt; }
    public LocalDate getStartDate() { return startDate; }
    public boolean isStartDateCustom() { return startDateCustom; }
    public Long getGuidelineVersionId() { return guidelineVersionId; }
    public CycleSource getCycleSource() { return cycleSource; }
    public RoutineModificationReason getModificationReason() { return modificationReason; }
    public String getModificationReasonNote() { return modificationReasonNote; }
    public Instant getUserModifiedAt() { return userModifiedAt; }
    public String getFoodName() { return foodName; }
}
