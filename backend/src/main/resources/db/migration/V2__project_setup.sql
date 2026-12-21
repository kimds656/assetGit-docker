-- 프로젝트 추가(SCM-910): 시스템마다 새 저장소의 템플릿 저장소. 없으면 빈 저장소로 만든다.
ALTER TABLE scm_system ADD COLUMN template_repo VARCHAR(100);
UPDATE scm_system SET template_repo = 'icam-template' WHERE system_id = 'icam';
