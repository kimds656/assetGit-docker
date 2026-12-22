-- 사용자 관리(SCM-900) · 프로젝트 알림 메일(SCM-925)

-- 자체 계정(source=LOCAL) 비밀번호. AD 계정은 비움. 값은 {bcrypt} 해시만.
ALTER TABLE scm_user ADD COLUMN password_hash VARCHAR(100);
ALTER TABLE scm_user ADD COLUMN updated_at TIMESTAMPTZ;

-- 프로젝트(저장소)별 대표 알림 메일. 받는 주소는 쉼표로 여러 개.
CREATE TABLE scm_project_notify (
    repo_full_name VARCHAR(200) PRIMARY KEY,           -- 조직/저장소
    emails         VARCHAR(1000) NOT NULL DEFAULT '',
    events         VARCHAR(300)  NOT NULL DEFAULT 'pull_request,release,workflow_run',
    enabled        BOOLEAN       NOT NULL DEFAULT true,
    last_sent_at   TIMESTAMPTZ,
    last_result    VARCHAR(300),
    updated_by     VARCHAR(100),
    updated_at     TIMESTAMPTZ   NOT NULL DEFAULT now()
);
