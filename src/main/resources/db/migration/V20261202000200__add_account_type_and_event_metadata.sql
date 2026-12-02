ALTER TABLE users ADD COLUMN account_type VARCHAR(20) NOT NULL DEFAULT 'GENERAL';

-- 이미 유형을 명시한 그룹만 이관한다. 사용자 지정 평가 그룹명은 그대로 보존한다.
UPDATE users
SET account_type = UPPER(TRIM(test_cohort))
WHERE REGEXP_LIKE(CONCAT(UPPER(TRIM(test_cohort)), '#'),
                  '^(GENERAL|TEAM|DEMO|TESTER_NONKEEPER|EVAL)#$',
                  'c');

CREATE INDEX idx_users_account_type_cohort ON users (account_type, test_cohort);

ALTER TABLE events ADD COLUMN platform VARCHAR(10) NULL;
ALTER TABLE events ADD COLUMN clock_skew BOOLEAN NOT NULL DEFAULT FALSE;

CREATE INDEX idx_events_user_occurred_at ON events (user_id, occurred_at);
