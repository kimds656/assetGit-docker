# assetGit 개발 PC 첫 준비 (Windows PowerShell 5.1 이상). 다시 실행해도 된다(있으면 건너뜀).
#  1) secrets/ 비밀값 파일 만들기(무작위). 값은 화면에 내지 않는다 → Docker 볼륨 asset-cms-secrets 로 복사
#     (소스 폴더를 붙이지 않는 이유: exFAT·네트워크 드라이브는 Docker Desktop 이 bind mount 하지 못함)
#  2) Gitea·Gitea DB 기동 → 서비스 계정 assetgit(사이트 관리자) + 토큰 → secrets/gitea_service_token
#  3) 시험 조직 icam, 팀 developers, 개발 계정 dev-admin·dev01 (application-local.yml 의 가짜 계정과 같은 아이디)
#  4) 전체 기동
# 사용: powershell -ExecutionPolicy Bypass -File scripts/local-init.ps1
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root
$secrets = Join-Path $root 'secrets'
$utf8 = New-Object System.Text.UTF8Encoding $false

function New-RandomBytes([int]$n) {
    $b = New-Object byte[] $n
    [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b)
    return $b
}
function Write-Secret([string]$name, [string]$value, [switch]$Force) {
    $p = Join-Path $secrets $name
    if ((Test-Path $p) -and -not $Force -and (Get-Item $p).Length -gt 0) { Write-Host "  $name : 있음(건너뜀)"; return }
    [System.IO.File]::WriteAllText($p, $value, $utf8)
    Write-Host "  $name : 만듦"
}
# secrets/ 파일과 JDBC 드라이버 jar 를 볼륨으로 복사(docker cp 는 CLI 가 파일을 읽으므로 드라이브 종류와 무관)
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
function Sync-Secrets {
    Sync-Volume 'asset-cms-secrets' $secrets '*'
    $jdbcHost = if ($env:JDBC_DRIVER_DIR_HOST) { $env:JDBC_DRIVER_DIR_HOST } else { Join-Path $secrets 'jdbc' }
    Sync-Volume 'asset-cms-jdbc' $jdbcHost '*.jar'
}

function Get-RandomText([int]$n) { return [Convert]::ToBase64String((New-RandomBytes $n)).TrimEnd('=').Replace('+', 'A').Replace('/', 'B') }

Write-Host '[1/4] 비밀값 파일'
New-Item -ItemType Directory -Force (Join-Path $secrets 'jdbc') | Out-Null
# 예전 이름 cms_db_password 가 있으면 이름만 바꿈(기존 DB 비밀번호 그대로)
$old = Join-Path $secrets 'cms_db_password'; $new = Join-Path $secrets 'assetgit_db_password'
if ((Test-Path $old) -and -not (Test-Path $new)) { Move-Item $old $new; Write-Host '  cms_db_password → assetgit_db_password : 이름 바꿈' }
Write-Secret 'assetgit_db_password' (Get-RandomText 24)
Write-Secret 'gitea_db_password' (Get-RandomText 24)
Write-Secret 'webhook_secret' (Get-RandomText 32)
Write-Secret 'master_key' ([Convert]::ToBase64String((New-RandomBytes 32)))
foreach ($f in 'gitea_service_token', 'runner_token') {
    $p = Join-Path $secrets $f
    if (-not (Test-Path $p)) { [System.IO.File]::WriteAllText($p, '', $utf8) }
}
Sync-Secrets
Write-Host '  볼륨 asset-cms-secrets, asset-cms-jdbc : 복사함'

Write-Host '[2/4] Gitea 기동'
docker compose up -d gitea-db gitea
if ($LASTEXITCODE -ne 0) { throw 'Gitea 기동 실패' }
$port = if ($env:GITEA_HTTP_PORT) { $env:GITEA_HTTP_PORT } else { '13000' }
$base = "http://127.0.0.1:$port/api/v1"
for ($i = 0; $i -lt 60; $i++) {
    try { Invoke-RestMethod "http://127.0.0.1:$port/api/healthz" -TimeoutSec 3 | Out-Null; break } catch { Start-Sleep 2 }
    if ($i -eq 59) { throw 'Gitea 가 응답하지 않습니다' }
}

$tokenFile = Join-Path $secrets 'gitea_service_token'
if ((Get-Item $tokenFile).Length -eq 0) {
    docker compose exec -T -u git gitea gitea admin user create --admin --username assetgit `
        --email assetgit@example.invalid --random-password --must-change-password=false 2>&1 | Out-Null
    $token = docker compose exec -T -u git gitea gitea admin user generate-access-token `
        --username assetgit --token-name ("assetgit-" + (Get-Date -Format 'yyyyMMddHHmmss')) --scopes all --raw
    if ($LASTEXITCODE -ne 0 -or -not $token) { throw '서비스 토큰 발급 실패' }
    [System.IO.File]::WriteAllText($tokenFile, ($token | Select-Object -Last 1).Trim(), $utf8)
    Write-Host '  서비스 계정 assetgit 토큰 : 만듦'
    Sync-Secrets
} else {
    Write-Host '  서비스 계정 토큰 : 있음(건너뜀)'
}
$h = @{ Authorization = 'token ' + ([System.IO.File]::ReadAllText($tokenFile).Trim()) }

function Invoke-Gitea([string]$method, [string]$path, $body) {
    $params = @{ Method = $method; Uri = ($base + $path); Headers = $h; ContentType = 'application/json; charset=utf-8' }
    # 바이트 배열은 직접 대입한다. $(...)나 if 식으로 넘기면 PowerShell 이 배열을 풀어 숫자 목록으로 보낸다
    if ($body) { $params.Body = [System.Text.Encoding]::UTF8.GetBytes(($body | ConvertTo-Json -Depth 5)) }
    try {
        return Invoke-RestMethod @params
    } catch {
        $code = $_.Exception.Response.StatusCode.value__
        $msg = "$($_.ErrorDetails.Message)"
        if ($code -eq 409 -or ($code -eq 422 -and $msg -match 'already|exist')) { Write-Host "  (이미 있음: $method $path)"; return $null }
        throw "Gitea $method $path 실패($code): $($_.ErrorDetails.Message)"
    }
}

Write-Host '[3/4] 시험 조직·사용자'
Invoke-Gitea POST '/orgs' @{ username = 'icam'; full_name = 'ICAM'; visibility = 'private' } | Out-Null
$teams = Invoke-Gitea GET '/orgs/icam/teams'
$dev = $teams | Where-Object { $_.name -eq 'developers' }
if (-not $dev) {
    $dev = Invoke-Gitea POST '/orgs/icam/teams' @{ name = 'developers'; permission = 'write'; includes_all_repositories = $true;
        units = @('repo.code', 'repo.issues', 'repo.pulls', 'repo.releases', 'repo.wiki', 'repo.actions') }
}
$owners = $teams | Where-Object { $_.name -eq 'Owners' }
foreach ($u in @(@{ name = 'dev-admin'; team = $owners.id }, @{ name = 'dev01'; team = $dev.id })) {
    Invoke-Gitea POST '/admin/users' @{ username = $u.name; email = "$($u.name)@example.invalid";
        password = (Get-RandomText 24); must_change_password = $false } | Out-Null
    Invoke-Gitea PUT "/teams/$($u.team)/members/$($u.name)" $null | Out-Null
    Write-Host "  $($u.name) : 준비됨"
}
Invoke-Gitea POST '/orgs/icam/repos' @{ name = 'sample'; auto_init = $true; default_branch = 'dev'; private = $true } | Out-Null

Write-Host '[4/4] 전체 기동'
docker compose up -d --build
if ($LASTEXITCODE -ne 0) { throw '기동 실패' }
Write-Host ''
Write-Host "화면  : http://127.0.0.1:$(if ($env:ASSETGIT_WEB_PORT) { $env:ASSETGIT_WEB_PORT } else { '18088' })  (dev-admin / dev-admin-pw)"
Write-Host "Gitea : http://127.0.0.1:$port  (서버 관리자 비상용)"
