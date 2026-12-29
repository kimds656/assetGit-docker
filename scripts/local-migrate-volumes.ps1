# assetGit 개발 PC: docker 볼륨을 예전 이름(asset-cms_*·asset-cms-*)에서 새 이름(assetgit-*)으로 옮긴다. 한 번만.
#  1) 돌고 있는 컨테이너 내림(예전 프로젝트 asset-cms 와 지금 프로젝트 assetgit). 볼륨은 지우지 않는다
#  2) 비밀값: secrets/cms_db_password → assetgit_db_password 이름 바꿈, 볼륨 assetgit-secrets 로 복사
#  3) Gitea·Gitea DB·실행기 볼륨: 그대로 복사 (asset-cms_gitea-data → assetgit-gitea-data 등)
#  4) 플랫폼 DB: DB 이름·계정이 assetcms → assetgit 으로 바뀌므로 덤프 → 새 볼륨 assetgit-db-data 의 새 DB 로 복원
#  5) local-init.ps1 실행(JDBC 볼륨 채움, Gitea 확인, 전체 기동)
# 새 볼륨이 이미 있으면 그 단계는 건너뛴다. 예전 볼륨은 남겨 두므로 확인 뒤 마지막에 나오는 명령으로 직접 지운다.
# 사용: powershell -ExecutionPolicy Bypass -File scripts/local-migrate-volumes.ps1
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root
$secrets = Join-Path $root 'secrets'

function Test-Volume([string]$n) { return [bool](docker volume ls -q --filter "name=^$n$") }
function Invoke-Docker { & docker @args; if ($LASTEXITCODE -ne 0) { throw "docker $($args -join ' ') 실패" } }
# local-init.ps1 과 같은 방식: 파일을 docker cp 로 볼륨에 넣음
function Sync-Volume([string]$volume, [string]$from, [string]$filter) {
    docker volume create $volume | Out-Null
    $helper = "assetgit-sync-" + [Guid]::NewGuid().ToString('N').Substring(0, 8)
    docker create --name $helper -v "${volume}:/v" alpine:3 sh -c 'chmod 0444 /v/* 2>/dev/null; true' | Out-Null
    try {
        Get-ChildItem -Path $from -File -Filter $filter | ForEach-Object { docker cp $_.FullName "${helper}:/v/$($_.Name)" | Out-Null }
        docker start -a $helper | Out-Null
    } finally {
        docker rm -f $helper | Out-Null
    }
}

Write-Host '[1/5] 컨테이너 내림 (볼륨은 그대로)'
$old = @(docker ps -aq --filter 'label=com.docker.compose.project=asset-cms')
if ($old.Count -gt 0 -and $old[0]) { Invoke-Docker rm -f @old | Out-Null; Write-Host "  예전 프로젝트 asset-cms 컨테이너 $($old.Count)개 지움" }
$cur = @(docker ps -aq --filter 'label=com.docker.compose.project=assetgit')
if ($cur.Count -gt 0 -and $cur[0]) { Invoke-Docker rm -f @cur | Out-Null; Write-Host "  프로젝트 assetgit 컨테이너 $($cur.Count)개 지움" }

Write-Host '[2/5] 비밀값'
$oldPw = Join-Path $secrets 'cms_db_password'; $newPw = Join-Path $secrets 'assetgit_db_password'
if ((Test-Path $oldPw) -and -not (Test-Path $newPw)) { Move-Item $oldPw $newPw; Write-Host '  cms_db_password → assetgit_db_password : 이름 바꿈' }
if (-not (Test-Path $newPw)) { throw 'secrets/assetgit_db_password 가 없습니다. 처음 준비라면 이 셸 대신 local-init.ps1 을 실행하세요' }
Sync-Volume 'assetgit-secrets' $secrets '*'
Write-Host '  볼륨 assetgit-secrets : 복사함'

Write-Host '[3/5] Gitea·Gitea DB·실행기 볼륨 복사'
foreach ($p in @(@('asset-cms_gitea-data', 'assetgit-gitea-data'), @('asset-cms_gitea-db-data', 'assetgit-gitea-db-data'), @('asset-cms_runner-data', 'assetgit-runner-data'))) {
    $from = $p[0]; $to = $p[1]
    if (-not (Test-Volume $from)) { Write-Host "  $from : 없음(건너뜀)"; continue }
    if (Test-Volume $to) { Write-Host "  $to : 이미 있음(건너뜀)"; continue }
    Invoke-Docker volume create $to | Out-Null
    try {
        Invoke-Docker run --rm -v "${from}:/from:ro" -v "${to}:/to" alpine:3 sh -c 'cp -a /from/. /to/'
    } catch {
        docker volume rm $to | Out-Null; throw
    }
    Write-Host "  $from → $to : 복사함"
}

Write-Host '[4/5] 플랫폼 DB (assetcms → assetgit)'
if (Test-Volume 'assetgit-db-data') {
    Write-Host '  assetgit-db-data : 이미 있음(건너뜀)'
} elseif (-not (Test-Volume 'asset-cms_cms-db-data')) {
    Write-Host '  asset-cms_cms-db-data : 없음(건너뜀, 빈 DB 로 시작)'
} else {
    $dump = Join-Path $env:TEMP ("assetgit-migrate-" + [Guid]::NewGuid().ToString('N').Substring(0, 8) + ".dump")
    $tmp = 'assetgit-migrate-old'
    if (docker ps -aq --filter "name=^$tmp$") { docker rm -f $tmp | Out-Null }
    Invoke-Docker run -d --name $tmp -v 'asset-cms_cms-db-data:/var/lib/postgresql/data' postgres:16 | Out-Null
    try {
        for ($i = 0; $i -lt 60; $i++) { docker exec $tmp pg_isready -U assetcms -d assetcms | Out-Null; if ($LASTEXITCODE -eq 0) { break }; Start-Sleep 2 }
        if ($LASTEXITCODE -ne 0) { throw '예전 플랫폼 DB 가 뜨지 않습니다' }
        Invoke-Docker exec $tmp pg_dump -U assetcms -d assetcms -Fc -f /tmp/db.dump
        Invoke-Docker cp "${tmp}:/tmp/db.dump" $dump
        Write-Host '  예전 DB 덤프함'
    } finally {
        docker rm -f $tmp | Out-Null
    }
    try {
        Invoke-Docker compose up -d assetgit-db
        for ($i = 0; $i -lt 60; $i++) { docker compose exec -T assetgit-db pg_isready -U assetgit -d assetgit | Out-Null; if ($LASTEXITCODE -eq 0) { break }; Start-Sleep 2 }
        if ($LASTEXITCODE -ne 0) { throw '새 플랫폼 DB 가 뜨지 않습니다' }
        Invoke-Docker compose cp $dump assetgit-db:/tmp/db.dump
        Invoke-Docker compose exec -T assetgit-db pg_restore -U assetgit -d assetgit --no-owner --no-privileges --role=assetgit /tmp/db.dump
        $n = (docker compose exec -T assetgit-db psql -U assetgit -d assetgit -tAc 'SELECT count(*) FROM flyway_schema_history') -join ''
        Write-Host "  새 DB assetgit 으로 복원함 (Flyway 이력 $($n.Trim())건)"
    } catch {
        Write-Host '  !! 복원 실패: 새 볼륨을 지우고 다시 실행하세요 → docker compose down; docker volume rm assetgit-db-data' -ForegroundColor Red
        throw
    } finally {
        Remove-Item $dump -ErrorAction SilentlyContinue
    }
}

Write-Host '[5/5] local-init 실행 (JDBC 볼륨, Gitea, 전체 기동)'
& (Join-Path $PSScriptRoot 'local-init.ps1')

Write-Host ''
Write-Host '옮기기 끝. 화면에서 데이터(사용자·저장소·요청)가 그대로인지 확인한 뒤 예전 볼륨을 지운다:'
Write-Host '  docker volume rm asset-cms_cms-db-data asset-cms_gitea-data asset-cms_gitea-db-data asset-cms-secrets asset-cms-jdbc'
Write-Host '  (asset-cms_runner-data 가 있으면 함께)'
