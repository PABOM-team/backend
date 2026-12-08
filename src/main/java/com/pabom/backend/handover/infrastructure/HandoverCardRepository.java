package com.pabom.backend.handover.infrastructure;

import com.pabom.backend.handover.domain.HandoverCard;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.*;

public interface HandoverCardRepository extends JpaRepository<HandoverCard, Long> {
    Optional<HandoverCard> findBySenderIdAndRequestId(Long senderId, String requestId);
    List<HandoverCard> findAllBySenderIdOrderByCreatedAtDescIdDesc(Long senderId);
    boolean existsByCodeHash(String codeHash);

    @Query("select c.senderId from HandoverCard c where c.codeHash = :codeHash")
    Optional<Long> findSenderByCodeHash(String codeHash);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from HandoverCard c where c.codeHash = :codeHash")
    Optional<HandoverCard> lockByCodeHash(String codeHash);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from HandoverCard c where c.activePetId = :petId")
    Optional<HandoverCard> lockActiveByPet(Long petId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from HandoverCard c where c.id = :id")
    Optional<HandoverCard> lockById(Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from HandoverCard c where c.senderId = :senderId order by c.id")
    List<HandoverCard> lockAllBySender(Long senderId);

    @Query("""
            select c.id from HandoverCard c
            where c.status = com.pabom.backend.handover.domain.HandoverStatus.ACTIVE and c.expiresAt <= :now
            order by c.expiresAt, c.id
            """)
    List<Long> findExpired(Instant now, Pageable page);
}
