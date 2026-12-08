package com.pabom.backend.handover.domain;

import jakarta.persistence.*;

@Entity
@Table(name = "handover_photo_references")
public class HandoverPhotoReference {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long cardId;
    private Long fileId;

    protected HandoverPhotoReference() {}

    public HandoverPhotoReference(Long cardId, Long fileId) {
        this.cardId = cardId;
        this.fileId = fileId;
    }
}
