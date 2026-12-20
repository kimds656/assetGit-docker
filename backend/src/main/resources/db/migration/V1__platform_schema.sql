-- asset-cms 플랫폼 DB (PostgreSQL 16). 포털 설계서 9장 + asset-cms 추가 표.
-- 비밀값 열(*_enc)은 SecretCipher(AES-256-GCM) 암호문만 넣는다. 키는 DB 밖 파일.

-- 관리 대상 시스템: 시스템 1개 = Gitea 조직 1개(D8)
CREATE TABLE scm_system (
    system_id   VARCHAR(30) PRIMARY KEY,
    name        VARCHAR(100) NOT NULL,
    gitea_org   VARCHAR(40)  NOT NULL UNIQUE,
    owner_login VARCHAR(100),
    status      VARCHAR(10)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- 시스템별 확장 켜기: dbconfig(DB 형상), intake(소스 반입)
CREATE TABLE scm_system_ext (
    system_id  VARCHAR(30) NOT NULL REFERENCES scm_system,
    ext_id     VARCHAR(20) NOT NULL CHECK (ext_id IN ('dbconfig', 'intake')),
    enabled    BOOLEAN     NOT NULL DEFAULT false,
    config     JSONB       NOT NULL DEFAULT '{}'::jsonb,
    updated_by VARCHAR(100),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (system_id, ext_id)
);

-- 사용자. 처음 로그인하면 PENDING, 관리자 승인 뒤 ACTIVE(D4)
CREATE TABLE scm_user (
    user_id        BIGSERIAL PRIMARY KEY,
    login_name     VARCHAR(100) NOT NULL UNIQUE,
    source         VARCHAR(10)  NOT NULL CHECK (source IN ('AD', 'LOCAL')),
    email          VARCHAR(200),
    gitea_username VARCHAR(40) UNIQUE,              -- = 스키마 ID, 바꾸지 않음
    display_name   VARCHAR(100),
    status         VARCHAR(10)  NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'ACTIVE', 'INACTIVE')),
    approved_by    VARCHAR(100),
    approved_at    TIMESTAMPTZ,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE scm_user_role (
    user_id BIGINT      NOT NULL REFERENCES scm_user ON DELETE CASCADE,
    role    VARCHAR(30) NOT NULL CHECK (role IN ('PORTAL_ADMIN', 'AUDITOR')),
    PRIMARY KEY (user_id, role)
);

-- 개인 git 토큰: 값은 저장하지 않음
CREATE TABLE scm_git_token (
    token_id   BIGSERIAL PRIMARY KEY,
    user_id    BIGINT       NOT NULL REFERENCES scm_user,
    name       VARCHAR(100) NOT NULL,
    scopes     VARCHAR(200) NOT NULL,
    issued_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    revoked_at TIMESTAMPTZ
);

-- 관리 → Gitea 서버 연동(SCM-960). 서버는 1대라 한 줄만
CREATE TABLE scm_gitea_server (
    server_id          SMALLINT PRIMARY KEY CHECK (server_id = 1),
    base_url           VARCHAR(300) NOT NULL,       -- asset-cms → Gitea API(내부 주소)
    git_url            VARCHAR(300),                -- 개발 PC 복제 주소(https)
    ssh_url            VARCHAR(300),                -- 개발 PC 복제 주소(ssh, 선택)
    service_user       VARCHAR(40),                 -- 토큰 주인(사이트 관리자여야 Sudo 가능)
    token_enc          TEXT,
    webhook_secret_enc TEXT,
    last_test_result   VARCHAR(300),
    last_test_at       TIMESTAMPTZ,
    updated_by         VARCHAR(100),
    updated_at         TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- 관리 → DB 접속 정보(SCM-970). 시스템마다 용도별 1개
--   WORK 공용 작업 스키마 · CI CI 스키마 · DEV 기준 스키마(개발 배포) · PROD 운영 배포
--   ADMIN 관리 계정(db/admin) · READONLY asset-cms 조회용(변경 이력·드리프트 화면)
CREATE TABLE scm_db_connection (
    conn_id          BIGSERIAL PRIMARY KEY,
    system_id        VARCHAR(30)  NOT NULL REFERENCES scm_system,
    env_code         VARCHAR(10)  NOT NULL CHECK (env_code IN ('WORK', 'CI', 'DEV', 'PROD', 'ADMIN', 'READONLY')),
    db_type          VARCHAR(12)  NOT NULL CHECK (db_type IN ('TIBERO', 'ORACLE', 'POSTGRESQL', 'MYSQL', 'MSSQL', 'OTHER')),
    jdbc_url         VARCHAR(500) NOT NULL,
    username         VARCHAR(100) NOT NULL,
    password_enc     TEXT         NOT NULL,
    description      VARCHAR(300),
    secret_prefix    VARCHAR(41),                   -- Actions 비밀값 이름 접두어, 예: DB_WORK
    sync_target      VARCHAR(110) NOT NULL DEFAULT 'NONE',   -- NONE | ORG | REPO:<저장소>
    enabled          BOOLEAN      NOT NULL DEFAULT true,
    last_test_result VARCHAR(500),
    last_test_at     TIMESTAMPTZ,
    last_sync_at     TIMESTAMPTZ,
    updated_by       VARCHAR(100),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    UNIQUE (system_id, env_code),
    -- 운영·관리 계정은 조직 전체 비밀값 금지(DB 3단계 4A.4)
    CHECK (NOT (env_code IN ('PROD', 'ADMIN') AND sync_target = 'ORG'))
);

-- 웹훅 수신: 전달 ID 로 중복 제거
CREATE TABLE scm_webhook_event (
    delivery_id    VARCHAR(100) PRIMARY KEY,
    event          VARCHAR(50)  NOT NULL,
    repo_full_name VARCHAR(200),
    received_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    result         VARCHAR(20)  NOT NULL
);

-- 감사 기록. 운영에서는 앱 계정에 UPDATE·DELETE 권한을 주지 않는다(DBA 승인 스크립트로 분리 예정)
CREATE TABLE scm_audit_log (
    audit_id  BIGSERIAL PRIMARY KEY,
    at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    actor     VARCHAR(100) NOT NULL,
    action    VARCHAR(50)  NOT NULL,
    system_id VARCHAR(30),
    target    VARCHAR(200),
    detail    JSONB        NOT NULL DEFAULT '{}'::jsonb,
    client_ip VARCHAR(64)
);
CREATE INDEX ix_audit_at ON scm_audit_log (at);
CREATE INDEX ix_audit_actor ON scm_audit_log (actor, at);

-- DB 형상 확장: 오브젝트 작업 선점(DB 3단계 4.1)
CREATE TABLE scm_db_lock (
    system_id   VARCHAR(30)  NOT NULL REFERENCES scm_system,
    object_key  VARCHAR(200) NOT NULL,              -- 예: ICAM/procedure/SR_XXX
    holder      VARCHAR(40)  NOT NULL,              -- gitea 아이디
    branch      VARCHAR(200) NOT NULL,
    locked_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (system_id, object_key)
);

-- Spring Session JDBC (spring-session-jdbc schema-postgresql.sql 과 같음)
CREATE TABLE spring_session (
    primary_id            CHAR(36)     NOT NULL,
    session_id            CHAR(36)     NOT NULL,
    creation_time         BIGINT       NOT NULL,
    last_access_time      BIGINT       NOT NULL,
    max_inactive_interval INT          NOT NULL,
    expiry_time           BIGINT       NOT NULL,
    principal_name        VARCHAR(100),
    CONSTRAINT spring_session_pk PRIMARY KEY (primary_id)
);
CREATE UNIQUE INDEX spring_session_ix1 ON spring_session (session_id);
CREATE INDEX spring_session_ix2 ON spring_session (expiry_time);
CREATE INDEX spring_session_ix3 ON spring_session (principal_name);

CREATE TABLE spring_session_attributes (
    session_primary_id CHAR(36)     NOT NULL,
    attribute_name     VARCHAR(200) NOT NULL,
    attribute_bytes    BYTEA        NOT NULL,
    CONSTRAINT spring_session_attributes_pk PRIMARY KEY (session_primary_id, attribute_name),
    CONSTRAINT spring_session_attributes_fk FOREIGN KEY (session_primary_id)
        REFERENCES spring_session (primary_id) ON DELETE CASCADE
);

-- 첫 적용 대상 시스템
INSERT INTO scm_system (system_id, name, gitea_org) VALUES ('icam', 'ICAM 사무수탁', 'icam');
INSERT INTO scm_system_ext (system_id, ext_id, enabled, config) VALUES
    ('icam', 'dbconfig', true, '{"adapter": "tibero"}'::jsonb),
    ('icam', 'intake',   true, '{"profile": "pb"}'::jsonb);
