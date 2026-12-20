-- 개발 PC 전용(local 프로필에서만 실행). application-local.yml 의 가짜 계정과 같은 아이디.
INSERT INTO scm_user (login_name, source, gitea_username, display_name, status, approved_by, approved_at)
VALUES ('dev-admin', 'LOCAL', 'dev-admin', '개발 관리자', 'ACTIVE', 'seed', now()),
       ('dev01',     'LOCAL', 'dev01',     '개발자 1',   'ACTIVE', 'seed', now());
INSERT INTO scm_user_role (user_id, role)
SELECT user_id, 'PORTAL_ADMIN' FROM scm_user WHERE login_name = 'dev-admin';
