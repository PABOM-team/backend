package com.pabom.backend.careguideline.application.service;

import com.pabom.backend.auth.domain.error.AuthErrorCode;
import com.pabom.backend.careguideline.application.command.CareGuidelineImportFiles;
import com.pabom.backend.careguideline.application.csv.*;
import com.pabom.backend.careguideline.domain.entity.*;
import com.pabom.backend.careguideline.domain.error.CareGuidelineErrorCode;
import com.pabom.backend.careguideline.domain.type.*;
import com.pabom.backend.careguideline.infrastructure.persistence.*;
import com.pabom.backend.careguideline.presentation.response.*;
import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.record.domain.entity.CareItem;
import com.pabom.backend.record.domain.type.CareItemInputType;
import com.pabom.backend.record.infrastructure.persistence.CareItemJpaRepository;
import com.pabom.backend.species.domain.entity.*;
import com.pabom.backend.species.infrastructure.persistence.*;
import com.pabom.backend.user.domain.aggregate.User;
import com.pabom.backend.user.domain.repository.UserRepository;
import com.pabom.backend.user.domain.type.UserRole;
import com.pabom.backend.user.domain.type.UserStatus;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
@RequiredArgsConstructor
public class CareGuidelineImportService {
    private static final List<String> STAGE_HEADERS = List.of(
            "stage_code", "stage_name", "display_order", "has_own_guideline_rules", "guideline_fallback_stage");
    private static final List<String> ITEM_HEADERS = List.of(
            "item_code", "item_name", "record_type", "unit", "active", "suggested_existing_input_type",
            "outcome_allowed", "requires_input_model_extension");
    private static final List<String> STANDARD_HEADERS = List.of(
            "species_code", "stage_code", "item_code", "default_cycle_days", "min_days", "max_days",
            "record_type", "feed_result_set", "default_food_name", "default_enabled", "evidence_level",
            "evidence_source_label", "source_refs", "guideline_version");
    private static final List<String> THRESHOLD_HEADERS = List.of(
            "species_code", "sex", "ref_weight_g", "min_age_months", "hatch_adult_age_months", "guideline_version");
    private static final List<String> DESCRIPTION_HEADERS = List.of(
            "description_key", "description_text", "guideline_version");
    private static final String ENVIRONMENTS = "environments";
    private static final List<String> ENVIRONMENT_HEADERS = List.of(
            "species_code", "environment_code", "min_value", "max_value", "unit", "description",
            "evidence_source_label", "source_refs", "guideline_version");
    private static final Map<String, String> ENVIRONMENT_NAMES = Map.of(
            "DAY_TEMP", "주간 온도", "NIGHT_TEMP", "야간 온도", "BASKING_TEMP", "바스킹 온도",
            "HUMIDITY", "습도", "HEAT_SOURCE", "열원", "WATER_SUPPLY", "물 공급", "UVB", "UVB");
    private static final Pattern ENVIRONMENT_CODE_PATTERN = Pattern.compile("[A-Z][A-Z0-9_]{0,49}");
    private static final Pattern ENVIRONMENT_DECIMAL_PATTERN = Pattern.compile("[+-]?[0-9]{1,15}(?:\\.[0-9]{1,4})?");
    private static final Set<String> TEMPERATURE_CODES = Set.of("DAY_TEMP", "NIGHT_TEMP", "BASKING_TEMP");
    private static final Set<String> ENVIRONMENT_EVIDENCE_LABELS =
            Set.of("교재 확인", "출처 일치", "팀 결정: B 우선", "추론");
    private static final Set<String> STAGE_CODES = Set.of("JUVENILE", "ADULT", "UNKNOWN");
    private static final Set<String> RECORD_TYPES = Set.of("FEED", "OX", "WEIGHT");
    private static final Set<String> EVIDENCE_LEVELS = Set.of("VET_SOURCE", "TEXTBOOK", "TEAM_JUDGMENT");
    private static final Set<String> FEED_RESULT_SETS = Set.of("INSECT", "DIET", "WHOLE_PREY");
    private static final Set<String> THRESHOLD_SEXES = Set.of("ALL", "MALE", "FEMALE", "UNKNOWN");

    private final Utf8CsvParser parser;
    private final UserRepository users;
    private final SpeciesJpaRepository speciesRepository;
    private final LifeStageJpaRepository stageRepository;
    private final CareItemJpaRepository itemRepository;
    private final CareGuidelineVersionJpaRepository versionRepository;
    private final CareItemCodeMappingJpaRepository itemCodeMappingRepository;
    private final CareStandardJpaRepository standardRepository;
    private final CareStageThresholdJpaRepository thresholdRepository;
    private final CareItemDescriptionJpaRepository descriptionRepository;
    private final CareEnvironmentStandardJpaRepository environmentRepository;
    private final Clock clock;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CareGuidelineImportResponse importCsv(Long userId, String versionLabel,
            CareGuidelineImportMode mode, boolean publish, LocalDate effectiveFrom,
            CareGuidelineImportFiles files) {
        requireAdmin(userId);
        String normalizedVersion = versionLabel;
        requireNewVersion(normalizedVersion);

        List<ImportValidationIssue> issues = new ArrayList<>();
        validateImportParameters(normalizedVersion, mode, issues);
        if (publish && effectiveFrom == null) {
            issues.add(issue("request", null, "effectiveFrom", "REQUIRED_VALUE", "게시할 때 effectiveFrom은 필수입니다."));
        }

        CsvTable stagesTable = parser.parse("stages", files.stages(), STAGE_HEADERS, issues);
        CsvTable itemsTable = parser.parse("items", files.items(), ITEM_HEADERS, issues);
        CsvTable standardsTable = parser.parse("standards", files.standards(), STANDARD_HEADERS, issues);
        CsvTable thresholdsTable = parser.parse("stageThresholds", files.stageThresholds(), THRESHOLD_HEADERS, issues);
        CsvTable descriptionsTable = parser.parse("descriptions", files.descriptions(), DESCRIPTION_HEADERS, issues);

        Map<String, Species> species = speciesRepository.findAll().stream()
                .collect(Collectors.toMap(Species::getCode, Function.identity()));
        List<StageRow> stages = validateStages(stagesTable, issues);
        List<ItemRow> items = validateItems(itemsTable, issues);
        Map<String, StageRow> stageRows = uniqueMap(stages, StageRow::code);
        Map<String, ItemRow> itemRows = uniqueMap(items, ItemRow::code);
        validateCompatibilityItems(itemRows, issues);
        List<StandardRow> standards = validateStandards(
                standardsTable, normalizedVersion, species, stageRows, itemRows, issues);
        List<ThresholdRow> thresholds = validateThresholds(
                thresholdsTable, normalizedVersion, species, issues);
        List<DescriptionRow> descriptions = validateDescriptions(
                descriptionsTable, normalizedVersion, species, itemRows, issues);

        List<EnvironmentRow> environments = List.of();
        if (files.environments() != null) {
            CsvTable table = parser.parse(ENVIRONMENTS, files.environments(), ENVIRONMENT_HEADERS, issues);
            Map<String, Set<String>> stagesBySpecies = stagesBySpecies(standards);
            environments = validateEnvironments(table, normalizedVersion, species, stagesBySpecies, issues);
            if (publish) {
                validatePublishCoverage(stagesBySpecies, species.keySet(), issues);
            }
        }

        CareGuidelineImportResponse.ImportCounts counts = new CareGuidelineImportResponse.ImportCounts(
                stages.size(), items.size(), standards.size(), thresholds.size(), descriptions.size(), environments.size());
        if (!issues.isEmpty()) {
            throw new BusinessException(CareGuidelineErrorCode.GUIDELINE_IMPORT_INVALID,
                    new CareGuidelineImportErrorDetails(counts, withOriginalFileNames(issues, files)));
        }

        boolean dryRun = mode == CareGuidelineImportMode.DRY_RUN;
        if (!dryRun) {
            // 공용 카탈로그의 행으로 적재를 직렬화하고, 잠금 대기 중 커밋된 버전도 READ_COMMITTED로 확인한다.
            stageRepository.lockJuvenileForGuidelineImport().orElseThrow();
            requireNewVersion(normalizedVersion);
        }
        if (publish && versionRepository.existsByStatusAndEffectiveFrom(
                GuidelineVersionStatus.PUBLISHED, effectiveFrom)) {
            throw new BusinessException(CareGuidelineErrorCode.GUIDELINE_IMPORT_INVALID,
                    new CareGuidelineImportErrorDetails(counts, List.of(
                            issue("request", null, "effectiveFrom", "INVALID_VALUE",
                                    "같은 적용일에 게시된 가이드라인이 이미 있습니다."))));
        }

        GuidelineVersionStatus status = publish ? GuidelineVersionStatus.PUBLISHED : GuidelineVersionStatus.DRAFT;
        if (dryRun) {
            return new CareGuidelineImportResponse(normalizedVersion, mode, true, false, status, counts);
        }

        Instant now = clock.instant();
        CareGuidelineVersion version = saveVersion(normalizedVersion, publish, effectiveFrom, userId, now);
        persistStages(stages);
        persistItems(items);
        Map<String, LifeStage> persistedStages = stageRepository.findAll().stream()
                .collect(Collectors.toMap(LifeStage::getCode, Function.identity()));
        Map<String, CareItem> persistedItems = itemRepository.findAll().stream()
                .collect(Collectors.toMap(CareItem::getCode, Function.identity()));
        linkCompatibilityMappings(persistedItems);
        standardRepository.saveAll(standards.stream().map(row -> CareStandard.of(
                version.getId(), species.get(row.speciesCode()).getId(), persistedStages.get(row.stageCode()).getId(),
                persistedItems.get(row.itemCode()).getId(), row.defaultCycleDays(), row.minDays(), row.maxDays(),
                row.recordType(), row.feedResultSet(), row.defaultFoodName(), row.defaultEnabled(),
                row.evidenceLevel(), row.evidenceSourceLabel(), row.sourceRefs())).toList());
        thresholdRepository.saveAll(thresholds.stream().map(row -> CareStageThreshold.of(
                version.getId(), species.get(row.speciesCode()).getId(), row.sex(), row.refWeightG(),
                row.minAgeMonths(), row.hatchAdultAgeMonths())).toList());
        descriptionRepository.saveAll(descriptions.stream().map(row -> CareItemDescription.of(
                version.getId(), row.descriptionKey(),
                row.speciesCode() == null ? null : species.get(row.speciesCode()).getId(),
                persistedItems.get(row.itemCode()).getId(), row.descriptionText())).toList());
        if (!environments.isEmpty()) {
            saveEnvironments(version.getId(), species, environments);
        }
        return new CareGuidelineImportResponse(normalizedVersion, mode, true, true, status, counts);
    }

    // 환경 기준표 전체가 한 단위이므로 저장 도중 오류가 나면 그 버전에 추가한 모든 행을 롤백한다.
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CareEnvironmentImportResponse importEnvironments(Long userId, String versionLabel,
            CareGuidelineImportMode mode, MultipartFile file) {
        requireAdmin(userId);
        List<ImportValidationIssue> issues = new ArrayList<>();
        validateImportParameters(versionLabel, mode, issues);
        requireValidEnvironmentImport(file, 0, issues);

        boolean commit = mode == CareGuidelineImportMode.COMMIT;
        // 대상 버전만 잠가 서로 다른 코드의 동시 추가도 막는다. 신규 버전을 만드는 API-92의 단계 잠금은 필요하지 않다.
        CareGuidelineVersion version = (commit ? versionRepository.findByVersionLabelForUpdate(versionLabel)
                : versionRepository.findByVersionLabel(versionLabel))
                .filter(row -> row.getVersionLabel().equals(versionLabel))
                .orElseThrow(() -> new BusinessException(CareGuidelineErrorCode.GUIDELINE_VERSION_NOT_FOUND));

        // Dry Run 이후 다른 요청이 먼저 저장할 수 있어, COMMIT은 잠금 획득 뒤에도 같은 검증을 수행한다.
        if (version.getStatus() != GuidelineVersionStatus.PUBLISHED) {
            throw new BusinessException(CareGuidelineErrorCode.GUIDELINE_VERSION_NOT_PUBLISHED);
        }
        // 이미 일부 데이터가 있어도 공개된 환경 기준을 증분 변경하지 않도록 버전 전체를 기준으로 거절한다.
        if (environmentRepository.existsByGuidelineVersionId(version.getId())) {
            throw new BusinessException(CareGuidelineErrorCode.ENVIRONMENT_STANDARDS_ALREADY_IMPORTED);
        }

        Map<String, Species> species = speciesRepository.findAll().stream()
                .collect(Collectors.toMap(Species::getCode, Function.identity()));
        Map<String, Set<String>> stagesBySpecies = persistedStagesBySpecies(version.getId(), species);
        // 잘못 배치된 따옴표가 안내 문구를 바꾸지 않게 단독 적재에서는 CSV 필드 경계를 엄격하게 검사한다.
        CsvTable table = parser.parseStrict(ENVIRONMENTS, file, ENVIRONMENT_HEADERS, issues);
        List<EnvironmentRow> environments = validateEnvironments(table, versionLabel, species, stagesBySpecies, issues);
        requireValidEnvironmentImport(file, environments.size(), issues);

        if (commit) {
            // 기존 게시 버전을 참조해 환경 행만 저장한다. 기준 버전, 공용 카탈로그 및 개체의 일정에는 쓰지 않는다.
            saveEnvironments(version.getId(), species, environments);
        }
        return new CareEnvironmentImportResponse(versionLabel, mode, true, commit, environments.size());
    }

    private Map<String, Set<String>> persistedStagesBySpecies(Long versionId, Map<String, Species> species) {
        Map<Long, String> stageCodes = stageRepository.findAll().stream()
                .collect(Collectors.toMap(LifeStage::getId, LifeStage::getCode));
        Map<Long, Set<String>> stagesBySpeciesId = standardRepository.findAllByGuidelineVersionId(versionId).stream()
                .collect(Collectors.groupingBy(CareStandard::getSpeciesId, Collectors.mapping(
                        row -> stageCodes.get(row.getLifeStageId()), Collectors.toSet())));
        return species.values().stream().filter(row -> stagesBySpeciesId.containsKey(row.getId()))
                .collect(Collectors.toMap(Species::getCode, row -> stagesBySpeciesId.get(row.getId())));
    }

    private void requireValidEnvironmentImport(MultipartFile file, int count, List<ImportValidationIssue> issues) {
        if (!issues.isEmpty()) {
            throw new BusinessException(CareGuidelineErrorCode.GUIDELINE_IMPORT_INVALID,
                    new CareGuidelineImportErrorDetails(new CareGuidelineImportResponse.ImportCounts(0, 0, 0, 0, 0, count),
                            withOriginalFileNames(issues, Map.of(ENVIRONMENTS, originalName(file, "environments.csv")))));
        }
    }

    private void validateImportParameters(String versionLabel, CareGuidelineImportMode mode,
            List<ImportValidationIssue> issues) {
        if (versionLabel == null || versionLabel.isEmpty() || versionLabel.length() > 100) {
            issues.add(issue("request", null, "versionLabel", "INVALID_VALUE", "versionLabel은 1~100자여야 합니다."));
        } else if (!versionLabel.equals(versionLabel.trim())) {
            issues.add(issue("request", null, "versionLabel", "INVALID_VALUE", "versionLabel 앞뒤에 공백을 사용할 수 없습니다."));
        }
        if (mode == null) issues.add(issue("request", null, "mode", "REQUIRED_VALUE", "mode는 필수입니다."));
    }

    private void saveEnvironments(Long versionId, Map<String, Species> species, List<EnvironmentRow> environments) {
        environmentRepository.saveAll(environments.stream().map(row -> CareEnvironmentStandard.of(
                versionId, species.get(row.speciesCode()).getId(), row.code(),
                ENVIRONMENT_NAMES.getOrDefault(row.code(), row.code()), row.min(), row.max(),
                row.unit(), row.description(), row.evidenceLevel(), row.sourceLabel(), row.sourceRefs())).toList());
    }

    private void requireNewVersion(String versionLabel) {
        if (versionLabel != null && versionRepository.existsByVersionLabel(versionLabel)) {
            throw new BusinessException(CareGuidelineErrorCode.GUIDELINE_VERSION_DUPLICATED);
        }
    }

    private CareGuidelineVersion saveVersion(String versionLabel, boolean publish, LocalDate effectiveFrom,
            Long userId, Instant now) {
        try {
            return versionRepository.saveAndFlush(
                    CareGuidelineVersion.create(versionLabel, publish, effectiveFrom, userId, now));
        } catch (DataIntegrityViolationException exception) {
            // 사전 조회를 동시에 통과한 요청도 DB 고유 제약으로 하나만 저장한다.
            if (exception.getCause() instanceof ConstraintViolationException violation
                    && violation.getConstraintName() != null
                    && violation.getConstraintName().toLowerCase(Locale.ROOT)
                            .contains("uk_care_guideline_versions_label")) {
                throw new BusinessException(CareGuidelineErrorCode.GUIDELINE_VERSION_DUPLICATED);
            }
            throw exception;
        }
    }

    private void requireAdmin(Long userId) {
        User user = users.findById(userId).orElseThrow(() ->
                new BusinessException(CareGuidelineErrorCode.ADMIN_REQUIRED));
        if (user.getStatus() == UserStatus.WITHDRAWN) {
            throw new BusinessException(AuthErrorCode.USER_WITHDRAWN);
        }
        if (user.getRole() != UserRole.ADMIN) {
            throw new BusinessException(CareGuidelineErrorCode.ADMIN_REQUIRED);
        }
    }

    private List<StageRow> validateStages(CsvTable table, List<ImportValidationIssue> issues) {
        List<StageRow> result = new ArrayList<>(); Set<String> keys = new HashSet<>();
        for (CsvTable.Row row : table.rows()) {
            String code = required("stages", row, "stage_code", issues);
            String name = required("stages", row, "stage_name", issues);
            Integer order = positiveInt("stages", row, "display_order", issues);
            Boolean own = bool("stages", row, "has_own_guideline_rules", issues);
            String fallback = blankToNull(row.get("guideline_fallback_stage"));
            duplicate("stages", row, "stage_code", code, keys, issues);
            if (code != null && !STAGE_CODES.contains(code)) invalid("stages", row, "stage_code", "지원하지 않는 성장 단계 코드입니다.", issues);
            if (Boolean.FALSE.equals(own) && fallback == null) invalid("stages", row, "guideline_fallback_stage", "자체 규칙이 없으면 fallback 단계가 필요합니다.", issues);
            if (Boolean.TRUE.equals(own) && fallback != null) invalid("stages", row, "guideline_fallback_stage", "자체 규칙이 있는 단계에는 fallback을 지정할 수 없습니다.", issues);
            if (code != null && name != null && order != null && own != null) result.add(new StageRow(code, name, order, own, fallback, row.number()));
        }
        Set<String> found = result.stream().map(StageRow::code).collect(Collectors.toSet());
        for (String required : STAGE_CODES) if (!found.contains(required))
            issues.add(issue("stages", null, "stage_code", "REQUIRED_ROW_MISSING", "필수 성장 단계가 없습니다: " + required));
        Map<String, StageRow> byCode = uniqueMap(result, StageRow::code);
        for (StageRow row : result) if (row.fallback() != null && !byCode.containsKey(row.fallback()))
            issues.add(issue("stages", row.row(), "guideline_fallback_stage", "REFERENCE_NOT_FOUND", "fallback 성장 단계가 없습니다: " + row.fallback()));
        StageRow unknown = byCode.get("UNKNOWN");
        if (unknown != null && (unknown.ownRules() || !"JUVENILE".equals(unknown.fallback())))
            issues.add(issue("stages", unknown.row(), "guideline_fallback_stage", "INVALID_UNKNOWN_POLICY", "UNKNOWN은 JUVENILE fallback이어야 합니다."));
        return result;
    }

    private List<ItemRow> validateItems(CsvTable table, List<ImportValidationIssue> issues) {
        List<ItemRow> result = new ArrayList<>(); Set<String> keys = new HashSet<>();
        for (CsvTable.Row row : table.rows()) {
            String code = required("items", row, "item_code", issues);
            String name = required("items", row, "item_name", issues);
            String recordType = enumValue("items", row, "record_type", RECORD_TYPES, issues);
            String unit = blankToNull(row.get("unit"));
            Boolean active = bool("items", row, "active", issues);
            String inputRaw = required("items", row, "suggested_existing_input_type", issues);
            CareItemInputType inputType = null;
            if (inputRaw != null) try { inputType = CareItemInputType.valueOf(inputRaw); }
            catch (IllegalArgumentException e) { invalid("items", row, "suggested_existing_input_type", "지원하지 않는 입력 방식입니다.", issues); }
            Boolean outcomeAllowed = bool("items", row, "outcome_allowed", issues);
            Boolean extension = bool("items", row, "requires_input_model_extension", issues);
            duplicate("items", row, "item_code", code, keys, issues);
            if (code != null && name != null && recordType != null && active != null && inputType != null
                    && outcomeAllowed != null && extension != null)
                result.add(new ItemRow(code, name, recordType, unit, active, inputType, outcomeAllowed, extension, row.number()));
        }
        return result;
    }

    private List<StandardRow> validateStandards(CsvTable table, String version,
            Map<String, Species> species, Map<String, StageRow> stages, Map<String, ItemRow> items,
            List<ImportValidationIssue> issues) {
        List<StandardRow> result = new ArrayList<>(); Set<String> keys = new HashSet<>();
        for (CsvTable.Row row : table.rows()) {
            String speciesCode = required("standards", row, "species_code", issues);
            String stageCode = required("standards", row, "stage_code", issues);
            String itemCode = required("standards", row, "item_code", issues);
            Integer cycle = positiveInt("standards", row, "default_cycle_days", issues);
            Integer min = positiveInt("standards", row, "min_days", issues);
            Integer max = positiveInt("standards", row, "max_days", issues);
            String recordType = enumValue("standards", row, "record_type", RECORD_TYPES, issues);
            String feedSet = blankToNull(row.get("feed_result_set"));
            String food = blankToNull(row.get("default_food_name"));
            Boolean enabled = bool("standards", row, "default_enabled", issues);
            String evidence = enumValue("standards", row, "evidence_level", EVIDENCE_LEVELS, issues);
            String sourceLabel = required("standards", row, "evidence_source_label", issues);
            String sourceRefs = required("standards", row, "source_refs", issues);
            version("standards", row, version, issues);
            String key = speciesCode + "|" + stageCode + "|" + itemCode;
            duplicate("standards", row, "item_code", key, keys, issues);
            reference("standards", row, "species_code", speciesCode, species, issues);
            reference("standards", row, "stage_code", stageCode, stages, issues);
            reference("standards", row, "item_code", itemCode, items, issues);
            if ("UNKNOWN".equals(stageCode)) invalid("standards", row, "stage_code", "UNKNOWN에는 별도 기준을 등록할 수 없습니다.", issues);
            StageRow stage = stages.get(stageCode);
            if (stage != null && !stage.ownRules()) invalid("standards", row, "stage_code", "자체 규칙이 없는 단계입니다.", issues);
            ItemRow item = items.get(itemCode);
            if (item != null && recordType != null && !item.recordType().equals(recordType))
                invalid("standards", row, "record_type", "items.csv의 record_type과 일치하지 않습니다.", issues);
            if (cycle != null && min != null && max != null && !(min <= cycle && cycle <= max))
                invalid("standards", row, "default_cycle_days", "min_days <= default_cycle_days <= max_days여야 합니다.", issues);
            if ("FEED".equals(recordType)) {
                if (feedSet == null || !FEED_RESULT_SETS.contains(feedSet)) invalid("standards", row, "feed_result_set", "FEED 기준에는 유효한 feed_result_set이 필요합니다.", issues);
                if (food == null) invalid("standards", row, "default_food_name", "FEED 기준에는 default_food_name이 필요합니다.", issues);
            } else if (feedSet != null || food != null) {
                invalid("standards", row, "feed_result_set", "FEED가 아닌 기준에는 급여 기본값을 지정할 수 없습니다.", issues);
            }
            if (speciesCode != null && stageCode != null && itemCode != null && cycle != null && min != null && max != null
                    && recordType != null && enabled != null && evidence != null && sourceLabel != null && sourceRefs != null)
                result.add(new StandardRow(speciesCode, stageCode, itemCode, cycle, min, max, recordType,
                        feedSet, food, enabled, evidence, sourceLabel, sourceRefs));
        }
        return result;
    }

    private List<ThresholdRow> validateThresholds(CsvTable table, String version,
            Map<String, Species> species, List<ImportValidationIssue> issues) {
        List<ThresholdRow> result = new ArrayList<>(); Set<String> keys = new HashSet<>();
        for (CsvTable.Row row : table.rows()) {
            String speciesCode = required("stageThresholds", row, "species_code", issues);
            String sex = enumValue("stageThresholds", row, "sex", THRESHOLD_SEXES, issues);
            BigDecimal weight = positiveDecimal("stageThresholds", row, "ref_weight_g", issues);
            Integer minAge = positiveInt("stageThresholds", row, "min_age_months", issues);
            Integer hatchAge = positiveInt("stageThresholds", row, "hatch_adult_age_months", issues);
            version("stageThresholds", row, version, issues);
            duplicate("stageThresholds", row, "sex", speciesCode + "|" + sex, keys, issues);
            reference("stageThresholds", row, "species_code", speciesCode, species, issues);
            if (minAge != null && hatchAge != null && minAge > hatchAge)
                invalid("stageThresholds", row, "min_age_months", "min_age_months는 hatch_adult_age_months 이하여야 합니다.", issues);
            if (speciesCode != null && sex != null && weight != null && minAge != null && hatchAge != null)
                result.add(new ThresholdRow(speciesCode, sex, weight, minAge, hatchAge));
        }
        return result;
    }

    private List<DescriptionRow> validateDescriptions(CsvTable table, String version,
            Map<String, Species> species, Map<String, ItemRow> items, List<ImportValidationIssue> issues) {
        List<DescriptionRow> result = new ArrayList<>(); Set<String> keys = new HashSet<>();
        Map<String, String> speciesKeys = new HashMap<>();
        species.keySet().forEach(code -> speciesKeys.put(code.toLowerCase(Locale.ROOT).replace("_", ""), code));
        for (CsvTable.Row row : table.rows()) {
            String key = required("descriptions", row, "description_key", issues);
            String text = required("descriptions", row, "description_text", issues);
            version("descriptions", row, version, issues);
            duplicate("descriptions", row, "description_key", key, keys, issues);
            String speciesCode = null; String itemCode = null;
            if (key != null) {
                String[] parts = key.split("\\.", -1);
                if (parts.length != 2 || parts[0].isBlank() || parts[1].isBlank()) {
                    invalid("descriptions", row, "description_key", "description_key는 {species|*}.{item_code} 형식이어야 합니다.", issues);
                } else {
                    itemCode = parts[1];
                    if (!"*".equals(parts[0])) {
                        speciesCode = speciesKeys.get(parts[0].toLowerCase(Locale.ROOT).replace("_", ""));
                        if (speciesCode == null) invalid("descriptions", row, "description_key", "등록되지 않은 종 식별자입니다: " + parts[0], issues);
                    }
                    reference("descriptions", row, "description_key", itemCode, items, issues);
                }
            }
            if (key != null && text != null && itemCode != null && items.containsKey(itemCode)
                    && (key.startsWith("*.") || speciesCode != null))
                result.add(new DescriptionRow(key, speciesCode, itemCode, text));
        }
        return result;
    }

    private List<EnvironmentRow> validateEnvironments(CsvTable table, String expectedVersion,
            Map<String, Species> species, Map<String, Set<String>> stagesBySpecies,
            List<ImportValidationIssue> issues) {
        List<EnvironmentRow> result = new ArrayList<>();
        Set<String> keys = new HashSet<>();
        if (table.rows().isEmpty() && issues.stream().noneMatch(issue -> ENVIRONMENTS.equals(issue.file()))) {
            issues.add(issue(ENVIRONMENTS, null, null, "REQUIRED_ROW_MISSING", "환경 기준 행이 필요합니다."));
        }
        for (CsvTable.Row row : table.rows()) {
            int issueCount = issues.size();
            String speciesCode = required(ENVIRONMENTS, row, "species_code", issues);
            String code = required(ENVIRONMENTS, row, "environment_code", issues);
            String sourceLabel = enumValue(ENVIRONMENTS, row, "evidence_source_label",
                    ENVIRONMENT_EVIDENCE_LABELS, issues);
            String sourceRefs = environmentText(row, "source_refs", issues);
            String description = environmentText(row, "description", issues);
            String unit = blankToNull(row.get("unit"));
            BigDecimal min = environmentDecimal(row, "min_value", issues);
            BigDecimal max = environmentDecimal(row, "max_value", issues);

            version(ENVIRONMENTS, row, expectedVersion, issues);
            reference(ENVIRONMENTS, row, "species_code", speciesCode, species, issues);
            if (speciesCode != null && species.containsKey(speciesCode)
                    && !hasBothStages(stagesBySpecies.get(speciesCode))) {
                invalid(ENVIRONMENTS, row, "species_code", "같은 버전의 어린 개체 및 성체 관리 기준이 필요합니다.",
                        issues, "REFERENCE_NOT_FOUND");
            }
            if (code != null && !ENVIRONMENT_CODE_PATTERN.matcher(code).matches()) {
                invalid(ENVIRONMENTS, row, "environment_code", "대문자로 시작하는 영문 대문자·숫자·밑줄 1~50자를 사용하세요.", issues);
            }
            if (speciesCode != null && code != null) {
                duplicate(ENVIRONMENTS, row, "environment_code", speciesCode + "|" + code, keys, issues);
            }
            validateEnvironmentRange(row, code, unit, min, max, issues);

            if (issues.size() == issueCount) {
                // 출처 일치와 추론은 기존 근거 분류로 단정할 수 없어 원문 라벨만 보존한다.
                String evidenceLevel = switch (sourceLabel) {
                    case "교재 확인" -> "TEXTBOOK";
                    case "팀 결정: B 우선" -> "TEAM_JUDGMENT";
                    default -> null;
                };
                result.add(new EnvironmentRow(speciesCode, code, min, max, unit, description, evidenceLevel,
                        sourceLabel, sourceRefs));
            }
        }
        return result;
    }

    private void validateEnvironmentRange(CsvTable.Row row, String code, String unit, BigDecimal min,
            BigDecimal max, List<ImportValidationIssue> issues) {
        boolean temperature = code != null && TEMPERATURE_CODES.contains(code);
        boolean humidity = "HUMIDITY".equals(code);
        boolean hasMin = blankToNull(row.get("min_value")) != null;
        boolean hasMax = blankToNull(row.get("max_value")) != null;
        // 안내형 행은 범위를 비워 두고 문구를 보존한다. 필수 수치의 누락과 구분한다.
        if (hasMin != hasMax || (!hasMin && (humidity || temperature && !"BASKING_TEMP".equals(code)))) {
            invalid(ENVIRONMENTS, row, hasMin ? "max_value" : "min_value", "범위의 양 끝 값을 함께 입력하세요.", issues);
        }
        String requiredUnit = null;
        if (temperature) requiredUnit = "C";
        if (humidity) requiredUnit = "%";
        boolean validUnit = requiredUnit != null ? requiredUnit.equals(unit)
                : "C".equals(unit) || "%".equals(unit) || unit == null && !hasMin && !hasMax;
        if (!validUnit) {
            invalid(ENVIRONMENTS, row, "unit", "온도는 C, 습도는 %를 사용하며 수치 범위에는 단위가 필요합니다.", issues);
        }
        if (min != null && max != null && min.compareTo(max) > 0) {
            invalid(ENVIRONMENTS, row, "max_value", "최댓값은 최솟값 이상이어야 합니다.", issues);
        }
        if ("%".equals(unit) || humidity) {
            validatePercentage(row, "min_value", min, issues);
            validatePercentage(row, "max_value", max, issues);
        }
    }

    private void validatePercentage(CsvTable.Row row, String column, BigDecimal value,
            List<ImportValidationIssue> issues) {
        if (value != null && (value.signum() < 0 || value.compareTo(BigDecimal.valueOf(100)) > 0)) {
            invalid(ENVIRONMENTS, row, column, "백분율 범위는 0~100이어야 합니다.", issues);
        }
    }

    private BigDecimal environmentDecimal(CsvTable.Row row, String column, List<ImportValidationIssue> issues) {
        String value = blankToNull(row.get(column));
        if (value == null) return null;
        if (ENVIRONMENT_DECIMAL_PATTERN.matcher(value).matches()) return new BigDecimal(value);
        invalid(ENVIRONMENTS, row, column, "정수부 15자리, 소수부 4자리 이내의 숫자여야 합니다.", issues);
        return null;
    }

    private String environmentText(CsvTable.Row row, String column, List<ImportValidationIssue> issues) {
        String value = required(ENVIRONMENTS, row, column, issues);
        if (value != null && value.getBytes(StandardCharsets.UTF_8).length > 65_535) {
            invalid(ENVIRONMENTS, row, column, "UTF-8 기준 65,535바이트 이하여야 합니다.", issues);
        }
        return value;
    }

    private Map<String, Set<String>> stagesBySpecies(List<StandardRow> standards) {
        return standards.stream().collect(Collectors.groupingBy(StandardRow::speciesCode,
                Collectors.mapping(StandardRow::stageCode, Collectors.toSet())));
    }

    private boolean hasBothStages(Set<String> stages) {
        return stages != null && stages.contains("JUVENILE") && stages.contains("ADULT");
    }

    private void validatePublishCoverage(Map<String, Set<String>> stagesBySpecies, Set<String> catalog,
            List<ImportValidationIssue> issues) {
        // 적용 버전은 종별로 fallback하지 않으므로 새 게시가 기존 종의 조회를 끊지 않게 한다.
        catalog.stream().sorted().filter(code -> !hasBothStages(stagesBySpecies.get(code))).forEach(code ->
                issues.add(issue("standards", null, "species_code", "REQUIRED_ROW_MISSING",
                        "게시하려면 어린 개체 및 성체 관리 기준이 필요합니다: " + code)));
    }

    private void persistStages(List<StageRow> rows) {
        Map<String, LifeStage> stages = stageRepository.findAll().stream()
                .collect(Collectors.toMap(LifeStage::getCode, Function.identity()));
        for (StageRow row : rows) {
            LifeStage stage = stages.get(row.code());
            Long fallbackId = row.fallback() == null ? null : stages.get(row.fallback()).getId();
            stage.updateGuidelineMetadata(row.name(), row.displayOrder(), row.ownRules(), fallbackId);
        }
        stageRepository.saveAllAndFlush(stages.values());
    }

    private void persistItems(List<ItemRow> rows) {
        Map<String, CareItem> existing = itemRepository.findAll().stream()
                .collect(Collectors.toMap(CareItem::getCode, Function.identity()));
        List<CareItem> saved = new ArrayList<>();
        for (ItemRow row : rows) {
            CareItem item = existing.get(row.code());
            if (item == null) item = CareItem.guidelineItem(row.code(), row.name(), row.inputType(), row.unit(),
                    row.outcomeAllowed(), row.active(), row.recordType(), row.extension());
            else item.updateGuidelineMetadata(row.name(), row.inputType(), row.unit(), row.outcomeAllowed(),
                    row.active(), row.recordType(), row.extension());
            saved.add(item);
        }
        itemRepository.saveAllAndFlush(saved);
    }

    private void validateCompatibilityItems(Map<String, ItemRow> items, List<ImportValidationIssue> issues) {
        for (CareItemCodeMapping mapping : itemCodeMappingRepository.findAll()) {
            if (!items.containsKey(mapping.getGuidelineItemCode())) {
                issues.add(issue("items", null, "item_code", "REQUIRED_ROW_MISSING",
                        "기존 코드 호환성 매핑에 필요한 항목이 없습니다: " + mapping.getGuidelineItemCode()));
            }
        }
    }

    private void linkCompatibilityMappings(Map<String, CareItem> persistedItems) {
        List<CareItemCodeMapping> mappings = itemCodeMappingRepository.findAll();
        for (CareItemCodeMapping mapping : mappings) {
            CareItem guidelineItem = persistedItems.get(mapping.getGuidelineItemCode());
            if (guidelineItem != null) mapping.linkGuidelineItem(guidelineItem.getId());
        }
        itemCodeMappingRepository.saveAll(mappings);
    }

    private List<ImportValidationIssue> withOriginalFileNames(List<ImportValidationIssue> issues,
            CareGuidelineImportFiles files) {
        Map<String, String> names = Map.of(
                "stages", originalName(files.stages(), "stages.csv"),
                "items", originalName(files.items(), "items.csv"),
                "standards", originalName(files.standards(), "standards.csv"),
                "stageThresholds", originalName(files.stageThresholds(), "stage_thresholds.csv"),
                "descriptions", originalName(files.descriptions(), "descriptions.csv"),
                ENVIRONMENTS, originalName(files.environments(), "environments.csv"));
        return withOriginalFileNames(issues, names);
    }

    private List<ImportValidationIssue> withOriginalFileNames(List<ImportValidationIssue> issues,
            Map<String, String> names) {
        return issues.stream().map(issue -> new ImportValidationIssue(
                names.getOrDefault(issue.file(), issue.file()), issue.row(), issue.column(), issue.code(), issue.message()))
                .toList();
    }

    private String originalName(MultipartFile file, String fallback) {
        return file == null || file.getOriginalFilename() == null || file.getOriginalFilename().isBlank()
                ? fallback : file.getOriginalFilename();
    }

    private String required(String file, CsvTable.Row row, String column, List<ImportValidationIssue> issues) {
        String value = blankToNull(row.get(column));
        if (value == null) issues.add(issue(file, row.number(), column, "REQUIRED_VALUE", "필수값입니다."));
        return value;
    }
    private Boolean bool(String file, CsvTable.Row row, String column, List<ImportValidationIssue> issues) {
        String value = required(file, row, column, issues); if (value == null) return null;
        if ("true".equalsIgnoreCase(value)) return true; if ("false".equalsIgnoreCase(value)) return false;
        invalid(file, row, column, "true 또는 false여야 합니다.", issues); return null;
    }
    private Integer positiveInt(String file, CsvTable.Row row, String column, List<ImportValidationIssue> issues) {
        String value = required(file, row, column, issues); if (value == null) return null;
        try { int parsed = Integer.parseInt(value); if (parsed > 0) return parsed; }
        catch (NumberFormatException ignored) {}
        invalid(file, row, column, "1 이상의 정수여야 합니다.", issues); return null;
    }
    private BigDecimal positiveDecimal(String file, CsvTable.Row row, String column, List<ImportValidationIssue> issues) {
        String value = required(file, row, column, issues); if (value == null) return null;
        try { BigDecimal parsed = new BigDecimal(value); if (parsed.signum() > 0) return parsed; }
        catch (NumberFormatException ignored) {}
        invalid(file, row, column, "0보다 큰 숫자여야 합니다.", issues); return null;
    }
    private String enumValue(String file, CsvTable.Row row, String column, Set<String> allowed,
            List<ImportValidationIssue> issues) {
        String value = required(file, row, column, issues); if (value == null) return null;
        if (!allowed.contains(value)) { invalid(file, row, column, "허용값은 " + allowed + "입니다.", issues); return null; }
        return value;
    }
    private void version(String file, CsvTable.Row row, String expected, List<ImportValidationIssue> issues) {
        String actual = required(file, row, "guideline_version", issues);
        if (actual != null && expected != null && !actual.equals(expected))
            invalid(file, row, "guideline_version", "요청 versionLabel과 일치해야 합니다.", issues);
    }
    private <T> void reference(String file, CsvTable.Row row, String column, String key,
            Map<String, T> values, List<ImportValidationIssue> issues) {
        if (key != null && !values.containsKey(key)) invalid(file, row, column, "참조 코드를 찾을 수 없습니다: " + key, issues, "REFERENCE_NOT_FOUND");
    }
    private void duplicate(String file, CsvTable.Row row, String column, String key,
            Set<String> keys, List<ImportValidationIssue> issues) {
        if (key != null && !keys.add(key)) invalid(file, row, column, "중복된 값입니다: " + key, issues, "DUPLICATED_ROW");
    }
    private void invalid(String file, CsvTable.Row row, String column, String message, List<ImportValidationIssue> issues) {
        invalid(file, row, column, message, issues, "INVALID_VALUE");
    }
    private void invalid(String file, CsvTable.Row row, String column, String message,
            List<ImportValidationIssue> issues, String code) {
        issues.add(issue(file, row.number(), column, code, message));
    }
    private ImportValidationIssue issue(String file, Integer row, String column, String code, String message) {
        return new ImportValidationIssue(file, row, column, code, message);
    }
    private String blankToNull(String value) { return value == null || value.isBlank() ? null : value; }
    private <T> Map<String, T> uniqueMap(List<T> values, Function<T, String> key) {
        return values.stream().collect(Collectors.toMap(key, Function.identity(), (left, right) -> left, LinkedHashMap::new));
    }

    private record StageRow(String code, String name, int displayOrder, boolean ownRules, String fallback, int row) {}
    private record ItemRow(String code, String name, String recordType, String unit, boolean active,
            CareItemInputType inputType, boolean outcomeAllowed, boolean extension, int row) {}
    private record StandardRow(String speciesCode, String stageCode, String itemCode, int defaultCycleDays,
            int minDays, int maxDays, String recordType, String feedResultSet, String defaultFoodName,
            boolean defaultEnabled, String evidenceLevel, String evidenceSourceLabel, String sourceRefs) {}
    private record ThresholdRow(String speciesCode, String sex, BigDecimal refWeightG,
            int minAgeMonths, int hatchAdultAgeMonths) {}
    private record EnvironmentRow(String speciesCode, String code, BigDecimal min, BigDecimal max,
            String unit, String description, String evidenceLevel, String sourceLabel, String sourceRefs) {}
    private record DescriptionRow(String descriptionKey, String speciesCode, String itemCode, String descriptionText) {}
}
