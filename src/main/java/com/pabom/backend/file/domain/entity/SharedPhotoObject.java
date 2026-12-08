package com.pabom.backend.file.domain.entity;

import jakarta.persistence.*;

@Entity
@Table(name = "shared_photo_objects")
public class SharedPhotoObject {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(length = 500, nullable = false)
    private String storageKey;

    protected SharedPhotoObject() {}

    public SharedPhotoObject(String storageKey) {
        this.storageKey = storageKey;
    }

    public Long getId() { return id; }
}
