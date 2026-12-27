-- 운영 반영 요청·승인(운영 승인 게이트). 운영 DB 반영(db-deploy-prod)은 태그 v* 로 시작하는데,
-- 태그는 asset-cms 서비스 계정만 만들 수 있게 막고(ops/04-branch-protection.sh), 여기서 승인된 요청만 태그를 만든다.
-- 요청 때 대상 커밋(main 의 그 시점 커밋)을 고정한다. 승인 사이에 main 이 움직여도 승인한 커밋만 나간다.
CREATE TABLE scm_release_request (
    request_id     BIGSERIAL PRIMARY KEY,
    system_id      VARCHAR(50),
    repo           VARCHAR(200) NOT NULL,             -- 조직/저장소
    tag            VARCHAR(60)  NOT NULL,
    target_sha     VARCHAR(64)  NOT NULL,
    notes          TEXT,
    status         VARCHAR(20)  NOT NULL,             -- REQUESTED | TAGGING | TAGGED | REJECTED | CANCELLED | FAILED
    requested_by   VARCHAR(100) NOT NULL,             -- Gitea 아이디
    requested_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    decided_by     VARCHAR(100),
    decided_at     TIMESTAMPTZ,
    decision_note  TEXT,
    error          VARCHAR(500)
);
CREATE INDEX ix_scm_release_request_repo ON scm_release_request (repo, requested_at DESC);
-- 같은 태그로 열린(또는 만든) 요청은 하나만.
CREATE UNIQUE INDEX ux_scm_release_request_tag ON scm_release_request (repo, tag)
    WHERE status IN ('REQUESTED', 'TAGGING', 'TAGGED');
