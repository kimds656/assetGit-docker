# 개발 PC 최초 설정 (Windows PowerShell 5.1 이상). 저장소를 받은 뒤 저장소 폴더에서 한 번 실행한다.
#   powershell -ExecutionPolicy Bypass -File setup\dev-setup.ps1
# 하는 일: 도구 확인(git·JDK 21) → %USERPROFILE%\.asset-cms 폴더 → db 도구 jar 받기(Gitea 패키지)
#          → db.properties 견본 복사(없을 때만) → 저장소 git 설정 확인 → 다음 할 일 안내
# 개인 값(토큰·비밀번호)은 화면에서 입력받아 쓰기만 하고 저장하지 않는다. 접속 정보 파일은 사람이 직접 채운다.
param(
    [string]$GiteaUrl = '',
    [string]$Version = ''
)
$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot
$home2 = Join-Path $env:USERPROFILE '.asset-cms'

function Write-Ok($m)   { Write-Host "  [OK]   $m" -ForegroundColor Green }
function Write-Warn2($m) { Write-Host "  [주의] $m" -ForegroundColor Yellow }
function Write-Fail($m) { Write-Host "  [실패] $m" -ForegroundColor Red; exit 1 }

Write-Host '1) 도구 확인'
if (-not (Get-Command git -ErrorAction SilentlyContinue)) { Write-Fail 'git 이 없습니다. Git for Windows 를 설치하세요.' }
Write-Ok ((git --version) -join ' ')
if (-not (Get-Command java -ErrorAction SilentlyContinue)) { Write-Fail 'java 가 없습니다. JDK 21 을 설치하세요.' }
$jv = (cmd /c 'java -version 2>&1') -join ' '
if ($jv -notmatch 'version "21') { Write-Warn2 "JDK 21 이 아닌 것 같습니다: $jv" } else { Write-Ok 'JDK 21' }

Write-Host '2) 개인 설정 폴더'
if (-not (Test-Path $home2)) { New-Item -ItemType Directory -Path $home2 | Out-Null }
Write-Ok $home2

Write-Host '3) db 도구 받기'
if ($Version -eq '') { $Version = (Get-Content (Join-Path $repo 'tools\db-tools.version') -TotalCount 1).Trim() }
if ($GiteaUrl -eq '') {
    $origin = (git -C $repo remote get-url origin)
    if ($origin -match '^(https?://[^/]+)') { $GiteaUrl = $Matches[1] } else { Write-Fail "저장소 주소에서 Gitea 주소를 알 수 없습니다($origin). -GiteaUrl 로 주세요." }
}
$jar = Join-Path $home2 'db-tools.jar'
$sec = Read-Host -AsSecureString "Gitea 개인 토큰 (Gitea 화면 → 설정 → 애플리케이션에서 만든 것, 저장하지 않음)"
$tok = [Runtime.InteropServices.Marshal]::PtrToStringAuto([Runtime.InteropServices.Marshal]::SecureStringToBSTR($sec))
try {
    [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
    Invoke-WebRequest -UseBasicParsing -Headers @{ Authorization = "token $tok" } `
        -Uri "$GiteaUrl/api/packages/platform/generic/db-tools/$Version/db-tools.jar" -OutFile $jar
    Write-Ok "db-tools $Version → $jar"
} catch {
    Write-Fail "db 도구를 받지 못했습니다: $($_.Exception.Message)"
} finally { $tok = $null }

Write-Host '4) 접속 정보 파일'
$props = Join-Path $home2 'db.properties'
if (Test-Path $props) { Write-Ok "이미 있음: $props (그대로 둠)" }
else {
    Copy-Item (Join-Path $repo 'setup\db.properties.example') $props
    Write-Warn2 "견본을 복사했습니다. <…> 자리를 채우세요: $props"
}

Write-Host '5) 저장소 git 설정'
$name = (git -C $repo config user.name); $mail = (git -C $repo config user.email)
if (-not $name -or -not $mail) { Write-Warn2 'git user.name / user.email 이 없습니다: git config user.name "홍길동"; git config user.email "아이디@회사"' }
else { Write-Ok "$name <$mail>" }
$crlf = (git -C $repo ls-files --eol -- '*.sql' | Select-String 'w/crlf')
if ($crlf) { Write-Warn2 'CRLF 로 받은 SQL 파일이 있습니다. git rm --cached -r . ; git reset --hard 로 다시 받으세요(.gitattributes 적용).' } else { Write-Ok 'SQL 줄바꿈 LF' }

Write-Host ''
Write-Host '다음 할 일'
Write-Host "  1. $props 의 <…> 자리 채우기(개인 스키마 비밀번호는 처음 받은 것을 바꾼 값)"
Write-Host '  2. tools\db.cmd overlay sync        개인 스키마 동의어 만들기'
Write-Host '  3. tools\db.cmd overlay status      "덧씌운 오브젝트가 없습니다" 가 나오면 준비 끝'
Write-Host '  4. (선택) setup\CLAUDE.local.md.example 을 저장소 루트 CLAUDE.local.md 로 복사해 내 메모 작성'
