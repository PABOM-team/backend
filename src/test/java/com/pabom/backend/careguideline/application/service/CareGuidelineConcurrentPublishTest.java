package com.pabom.backend.careguideline.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pabom.backend.auth.domain.model.OAuthProvider;
import com.pabom.backend.careguideline.application.command.CareGuidelineImportFiles;
import com.pabom.backend.careguideline.domain.error.CareGuidelineErrorCode;
import com.pabom.backend.careguideline.domain.type.CareGuidelineImportMode;
import com.pabom.backend.careguideline.infrastructure.persistence.CareGuidelineVersionJpaRepository;
import com.pabom.backend.careguideline.presentation.response.CareGuidelineImportErrorDetails;
import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.user.domain.aggregate.User;
import com.pabom.backend.user.domain.repository.UserRepository;
import com.pabom.backend.user.domain.type.UserRole;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Files;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:pabom-guideline-concurrent;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.flyway.enabled=true"
})
@ActiveProfiles("test")
class CareGuidelineConcurrentPublishTest {
    private static final Path CSV_DIR = Path.of("src/docs/care-guidelines/v1_2");
    private static final LocalDate EFFECTIVE_FROM = LocalDate.of(2020, 1, 1);

    @Autowired CareGuidelineImportService service;
    @Autowired CareGuidelineVersionJpaRepository versions;
    @Autowired ApplicableCareGuidelineService applicable;
    @Autowired UserRepository users;

    @Test
    void allowsOnlyOneConcurrentPublicationAcrossFiveAndSixFileRequests() throws Exception {
        User admin = User.pending(OAuthProvider.GOOGLE, "guideline-concurrent-admin", "관리자", Instant.now());
        admin.activate(Instant.now());
        ReflectionTestUtils.setField(admin, "role", UserRole.ADMIN);
        Long adminId = users.save(admin).getId();
        var legacy = new CareGuidelineImportFiles(
                csv("stages", "stages_FINAL", "1.2"), csv("items", "items_FINAL", "1.2"),
                csv("standards", "standards_FINAL", "1.2"), csv("stageThresholds", "stage_thresholds_FINAL", "1.2"),
                csv("descriptions", "descriptions_FINAL", "1.2"));
        var withEnvironment = new CareGuidelineImportFiles(legacy.stages(), legacy.items(),
                csv("standards", "standards_FINAL", "next"), csv("stageThresholds", "stage_thresholds_FINAL", "next"),
                csv("descriptions", "descriptions_FINAL", "next"), csv("environments", "environments_DRAFT", "next"));
        var ready = new CountDownLatch(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> publish(adminId, "1.2", legacy, ready));
            var second = executor.submit(() -> publish(adminId, "next", withEnvironment, ready));
            assertThat(List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
        assertThat(versions.count()).isEqualTo(1);
        assertThat(applicable.requireApplicable().getEffectiveFrom()).isEqualTo(EFFECTIVE_FROM);

        for (var mode : CareGuidelineImportMode.values()) {
            var retry = new CareGuidelineImportFiles(legacy.stages(), legacy.items(),
                    csv("standards", "standards_FINAL", "retry"),
                    csv("stageThresholds", "stage_thresholds_FINAL", "retry"),
                    csv("descriptions", "descriptions_FINAL", "retry"));
            assertThatThrownBy(() -> service.importCsv(adminId, "retry", mode, true, EFFECTIVE_FROM, retry))
                    .isInstanceOfSatisfying(BusinessException.class, this::assertDateConflict);
        }
        assertThat(versions.count()).isEqualTo(1);
    }

    private boolean publish(Long adminId, String version, CareGuidelineImportFiles files,
            CountDownLatch ready) throws InterruptedException {
        ready.countDown();
        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        try {
            service.importCsv(adminId, version, CareGuidelineImportMode.COMMIT, true, EFFECTIVE_FROM, files);
            return true;
        } catch (BusinessException error) {
            assertDateConflict(error);
            return false;
        }
    }

    private void assertDateConflict(BusinessException error) {
        assertThat(error.errorCode()).isEqualTo(CareGuidelineErrorCode.GUIDELINE_IMPORT_INVALID);
        var details = (CareGuidelineImportErrorDetails) error.details();
        assertThat(details.errors()).singleElement().satisfies(issue -> {
            assertThat(issue.file()).isEqualTo("request");
            assertThat(issue.column()).isEqualTo("effectiveFrom");
            assertThat(issue.code()).isEqualTo("INVALID_VALUE");
        });
    }

    private MockMultipartFile csv(String part, String suffix, String version) throws IOException {
        String name = "pabom_v1_2_" + suffix + ".csv";
        String source = Files.readString(CSV_DIR.resolve(name));
        return new MockMultipartFile(part, name, "text/csv",
                source.replaceAll(",1\\.2(?=\\R|$)", "," + version).getBytes(StandardCharsets.UTF_8));
    }
}
