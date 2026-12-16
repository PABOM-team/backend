package com.pabom.backend.handover.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@Entity
@Table(name = "handover_receipts")
@NoArgsConstructor(access = lombok.AccessLevel.PROTECTED)
public class HandoverReceipt {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long receiverId;
    private String requestId;
    private String requestHash;
    private String codeHash;
    private Long petId;
    @Column(columnDefinition = "LONGTEXT")
    private String response;

    public HandoverReceipt(Long receiverId, String requestId, String requestHash, String codeHash,
            Long petId, String response) {
        this.receiverId = receiverId;
        this.requestId = requestId;
        this.requestHash = requestHash;
        this.codeHash = codeHash;
        this.petId = petId;
        this.response = response;
    }
}
