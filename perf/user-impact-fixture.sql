-- Executed through csv-baseline.mysql, which first checks the perf DB and SQL user.
INSERT INTO perf_csv_guard SELECT GET_LOCK('pabom_perf.csv_fixture', 10);
START TRANSACTION;

SELECT COUNT(*) INTO @fixture_users FROM users
WHERE provider = 'KAKAO' AND provider_id LIKE 'pabom-perf-impact-v1-%';
INSERT INTO perf_csv_guard VALUES (IF(@fixture_users IN (0, 10), 1, 0));
SET @create_fixture = @fixture_users = 0;

CREATE TEMPORARY TABLE impact_numbers AS
SELECT n FROM JSON_TABLE(
    '[1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24]',
    '$[*]' COLUMNS (n INT PATH '$')
) AS numbers;

INSERT INTO users (provider, provider_id, status, role, account_type, test_cohort, created_at, updated_at)
SELECT 'KAKAO', CONCAT('pabom-perf-impact-v1-', LPAD(n, 2, '0')), 'ACTIVE', 'USER',
       'GENERAL', 'PERF_USER_IMPACT', '2026-09-01', '2026-09-01'
FROM impact_numbers WHERE n <= 10 AND @create_fixture;

INSERT INTO pets (user_id, client_request_id, species_id, life_stage_id, name,
                  stage_certainty, sex, sex_certainty, created_at, updated_at)
SELECT u.id, UUID(), s.id, stage.id, CONCAT('Impact Pet ', n.n), 'CONFIRMED', 'UNKNOWN',
       'UNKNOWN', TIMESTAMP('2026-09-01') + INTERVAL n.n SECOND, '2026-09-01'
FROM users u
JOIN impact_numbers n ON n.n <= 5
JOIN species s ON s.code = 'CRESTED'
JOIN life_stages stage ON stage.code = 'ADULT'
WHERE u.provider = 'KAKAO' AND u.provider_id LIKE 'pabom-perf-impact-v1-%' AND @create_fixture;

INSERT INTO routines (pet_id, care_item_id, active, interval_days, cycle_source, start_date, updated_at)
SELECT p.id, i.id, TRUE, 1, 'USER_CUSTOM', '2026-09-01', '2026-09-01'
FROM pets p JOIN users u ON u.id = p.user_id JOIN care_items i ON i.code = 'WEIGHT' AND i.active
WHERE u.provider = 'KAKAO' AND u.provider_id LIKE 'pabom-perf-impact-v1-%' AND @create_fixture;

INSERT INTO care_records (user_id, pet_id, care_item_id, routine_id, client_request_id, request_hash,
                          record_type, source, occurred_at, time_precision, value_num,
                          revision_no, created_at, updated_at)
SELECT p.user_id, p.id, r.care_item_id, r.id, UUID(), SHA2(CONCAT(r.id, '/', n.n), 256),
       'DONE', 'MANUAL', TIMESTAMP('2026-09-01 03:00:00') + INTERVAL n.n DAY, 'DATE_ONLY',
       35 + n.n / 10, 1, '2026-10-01', '2026-10-01'
FROM routines r JOIN pets p ON p.id = r.pet_id JOIN users u ON u.id = p.user_id
CROSS JOIN impact_numbers n
WHERE u.provider = 'KAKAO' AND u.provider_id LIKE 'pabom-perf-impact-v1-%' AND @create_fixture;

INSERT INTO perf_csv_guard
SELECT IF(COUNT(*) = 10, 1, 0) FROM users u
WHERE u.provider = 'KAKAO' AND u.provider_id LIKE 'pabom-perf-impact-v1-%'
  AND u.status = 'ACTIVE' AND u.role = 'USER' AND u.account_type = 'GENERAL'
  AND (SELECT COUNT(*) FROM pets p WHERE p.user_id = u.id AND p.deleted_at IS NULL AND p.status = 'ACTIVE') = 5
  AND (SELECT COUNT(*) FROM routines r JOIN pets p ON p.id = r.pet_id
       WHERE p.user_id = u.id AND r.active AND r.interval_days = 1) = 5
  AND (SELECT COUNT(*) FROM care_records c WHERE c.user_id = u.id AND c.deleted_at IS NULL) = 120;
COMMIT;
