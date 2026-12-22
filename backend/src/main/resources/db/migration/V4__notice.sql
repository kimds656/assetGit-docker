-- 형상관리 알림(결정 R3): DB 재적재·동기화 같은 공용 작업 공지. 화면(알림 → 형상관리 공지)과 assetTalk 로 함께 보낸다.
CREATE TABLE scm_notice (
    notice_id    BIGSERIAL PRIMARY KEY,
    system_id    VARCHAR(50),
    kind         VARCHAR(30)  NOT NULL,          -- DB_WORK(공용 스키마 운영) 등
    level        VARCHAR(10)  NOT NULL,          -- INFO | WARN | OK | ERROR
    title        VARCHAR(300) NOT NULL,
    body         TEXT,
    link         VARCHAR(500),                   -- asset-cms 안 경로(/repos/...)
    created_by   VARCHAR(100) NOT NULL,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    talk_result  VARCHAR(200)                    -- assetTalk 발송 결과
);
CREATE INDEX ix_scm_notice_created ON scm_notice (created_at DESC);
