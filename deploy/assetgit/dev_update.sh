#!/usr/bin/env bash
# assetGit 개발 서버 업데이트 — FTP 로 소스를 올린 뒤 이것만 실행한다.
#   bash dev_update.sh               버전 = 빌드 시각
#   bash dev_update.sh 0.2.0         버전을 정해서
#   bash dev_update.sh --only backend  하나만(backend | frontend | dbtools)
# 1) .env 가 없으면 .env_dev.sample 을 복사하고 멈춘다 → vi .env 로 <...> 값을 채운 뒤 다시 실행
# 2) .env 가 있으면 그대로 쓰고, 견본에 새로 생긴 항목만 .env 끝에 덧붙인다(있는 값은 건드리지 않음)
# 3) .env 가 운용 서버용(SERVER_ROLE 이 다름)이면 멈춘다 — 운용 서버는 mng_update.sh
# 4) update.sh 실행: 빌드 → (운용) DB 백업 → 올림 → db-tools
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
SAMPLE=.env_dev.sample
WANT=dev

sed -i 's/\r$//' *.sh "$SAMPLE" 2>/dev/null || true
chmod +x *.sh 2>/dev/null || true

if [ ! -f .env ]; then
  cp "$SAMPLE" .env && chmod 600 .env
  echo "== .env 만듦($SAMPLE 복사). vi .env 로 <...> 값을 채운 뒤 다시: bash $0 $*"
  exit 0
fi
sed -i 's/\r$//' .env

have="$(sed -n 's/^SERVER_ROLE=\([a-z]*\).*/\1/p' .env | tail -1)"
if [ "${have:-dev}" != "$WANT" ]; then
  echo "!! 이 서버의 .env 는 SERVER_ROLE=${have:-dev} 입니다. $0 는 SERVER_ROLE=$WANT 서버용입니다." >&2
  echo "   맞는 스크립트를 쓰거나, 서버를 잘못 골랐으면 .env 를 확인하세요." >&2
  exit 1
fi

# 견본에 새로 생긴 항목을 .env 끝에 덧붙임
added=""
while IFS= read -r line; do
  [[ "$line" =~ ^([A-Za-z_][A-Za-z0-9_]*)= ]] || continue
  k="${BASH_REMATCH[1]}"
  grep -q "^$k=" .env || { echo "$line" >> .env; added="$added $k"; }
done < "$SAMPLE"
[ -n "$added" ] && echo "== .env 에 새 항목 덧붙임:$added (값 확인: vi .env)"

exec bash ./update.sh "$@"
