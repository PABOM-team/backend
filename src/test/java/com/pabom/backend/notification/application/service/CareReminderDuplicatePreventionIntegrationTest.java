package com.pabom.backend.notification.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.pabom.backend.auth.domain.model.OAuthProvider;
import com.pabom.backend.notification.application.port.PushSenderPort;
import com.pabom.backend.notification.application.port.PushSenderPort.SendTicket;
import com.pabom.backend.notification.domain.type.AppVariant;
import com.pabom.backend.notification.domain.type.PushPlatform;
import com.pabom.backend.notification.infrastructure.persistence.NotificationLogJpaRepository;
import com.pabom.backend.notification.infrastructure.persistence.PushTicketJpaRepository;
import com.pabom.backend.notification.infrastructure.persistence.PushTokenJpaRepository;
import com.pabom.backend.notification.application.command.RegisterPushTokenCommand;
import com.pabom.backend.careguideline.application.service.RoutineDueDateCalculator;
import com.pabom.backend.pet.domain.entity.Pet;
import com.pabom.backend.pet.domain.type.Certainty;
import com.pabom.backend.pet.domain.type.Sex;
import com.pabom.backend.pet.infrastructure.persistence.PetJpaRepository;
import com.pabom.backend.record.domain.entity.Routine;
import com.pabom.backend.record.infrastructure.persistence.CareItemJpaRepository;
import com.pabom.backend.record.infrastructure.persistence.CareRecordJpaRepository;
import com.pabom.backend.record.infrastructure.persistence.RoutineJpaRepository;
import com.pabom.backend.user.domain.aggregate.User;
import com.pabom.backend.user.infrastructure.persistence.UserJpaRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** 스케줄러가 같은 구간에 두 번(또는 서버 두 대에서) 돌아도 notification_logs UNIQUE로 하루 1건만 나간다. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:pabom-care-reminder;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "spring.jpa.hibernate.ddl-auto=validate", "spring.flyway.enabled=true"
})
@ActiveProfiles("test")
class CareReminderDuplicatePreventionIntegrationTest {

    /** 2026-11-21 09:05 Asia/Seoul */
    static final Instant NOW = Instant.parse("2026-11-21T00:05:00Z");

    @MockitoBean PushSenderPort sender;
    @Autowired CareReminderService careReminderService;
    @Autowired PushTokenService pushTokenService;
    @Autowired PushTokenJpaRepository pushTokens;
    @Autowired PushTicketJpaRepository pushTickets;
    @Autowired NotificationLogJpaRepository logs;
    @Autowired UserJpaRepository users;
    @Autowired PetJpaRepository pets;
    @Autowired CareItemJpaRepository careItems;
    @Autowired CareRecordJpaRepository records;
    @Autowired RoutineJpaRepository routines;
    @Autowired RoutineDueDateCalculator dueDates;

    private Long userId;
    private Long petId;
    private Long routineId;

    @AfterEach
    void cleanUp() {
        logs.deleteAll();
        pushTickets.deleteAll();
        pushTokens.deleteAll();
        if (routineId != null) routines.deleteById(routineId);
        if (petId != null) pets.deleteById(petId);
        if (userId != null) {
            users.deleteById(userId);
        }
    }

    @Test
    void sendsCareReminderForARepeatedOccurrenceOnlyOncePerMemberPerDay() {
        User user = User.pending(OAuthProvider.KAKAO, "care-reminder-dup", "닉네임", NOW);
        user.activate(NOW);
        userId = users.saveAndFlush(user).getId();
        petId = pets.saveAndFlush(Pet.create(userId, UUID.randomUUID().toString(), 1L, "레오",
                List.of(), null, null, null, null, Certainty.UNKNOWN, Sex.UNKNOWN,
                Certainty.UNKNOWN, null, NOW)).getId();
        Long itemId = careItems.findByCodeAndActiveTrue("FEEDING").orElseThrow().getId();
        var firstDue = dueDates.toServiceDate(NOW).minusDays(28);
        Instant storedDue = dueDates.toDateOnlyInstant(firstDue);
        routineId = routines.saveAndFlush(Routine.guideline(petId, itemId, 14, true, null,
                firstDue, storedDue, NOW)).getId();
        pushTokenService.register(userId, new RegisterPushTokenCommand(
                "ExponentPushToken[dup]", PushPlatform.IOS, AppVariant.PRODUCTION));
        given(sender.isConfigured()).willReturn(true);
        given(sender.send(anyList())).willReturn(List.of(SendTicket.ok("ticket-dup")));

        careReminderService.sendDueReminders();
        careReminderService.sendDueReminders();

        verify(sender, times(1)).send(anyList());
        assertThat(logs.findAll()).singleElement()
                .satisfies(log -> assertThat(log.getUserId()).isEqualTo(userId));
        assertThat(pushTickets.findAll()).singleElement()
                .satisfies(ticket -> assertThat(ticket.getTicketId()).isEqualTo("ticket-dup"));
        assertThat(records.findAllByUserId(userId)).isEmpty();
        assertThat(routines.findById(routineId).orElseThrow().getNextDueAt()).isEqualTo(storedDue);
    }

    @TestConfiguration
    static class FixedClock {
        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }
}
