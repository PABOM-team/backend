package com.pabom.backend.handover.infrastructure;

import com.pabom.backend.handover.domain.HandoverReceipt;
import java.util.Optional;
import org.springframework.data.jpa.repository.*;

public interface HandoverReceiptRepository extends JpaRepository<HandoverReceipt, Long> {
    Optional<HandoverReceipt> findByReceiverIdAndRequestId(Long receiverId, String requestId);
    boolean existsByCodeHash(String codeHash);

    @Modifying(flushAutomatically = true)
    @Query("delete from HandoverReceipt r where r.receiverId = :receiverId")
    void deleteForReceiver(Long receiverId);

    @Modifying(flushAutomatically = true)
    @Query("delete from HandoverReceipt r where r.petId = :petId")
    void deleteForPet(Long petId);
}
