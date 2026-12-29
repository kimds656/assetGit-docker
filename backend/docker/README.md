# backend/docker

- `entrypoint.sh`: 컨테이너 시작 스크립트. `ASSETGIT_DB_PASSWORD_FILE` 을 읽어 DB 비밀번호를 넣는다.
- `settings.xml`(선택, 저장소에 넣지 않음): 내부망 Maven 미러 설정. 있으면 이미지 빌드가 이것을 쓴다.
