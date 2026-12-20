# parity_sql Tibero 읽기 전용 실행기 — 32비트 Windows PowerShell + ODBC(Tibero 드라이버는 32비트만 있음).
#   C:\Windows\SysWOW64\WindowsPowerShell\v1.0\powershell.exe -NoProfile -ExecutionPolicy Bypass -File tibero_select.ps1 -Request req.json -Out resp.json
#   -CheckOnly : DB에 접속하지 않고 차단 규칙 판정만 출력(단위 테스트용)
# 접속정보는 환경변수 TB_SERVER/TB_PORT/TB_DB/TB_UID/TB_PWD 에서만 읽는다. 파일·출력에 기록하지 않는다.
# 차단 규칙(sqlguard.py 와 같은 규칙의 이중 차단): SELECT/WITH 시작 단일 문장만, DML/DDL/DCL/TCL/PLSQL 키워드·FOR UPDATE·
# LOCK TABLE·NEXTVAL/CURRVAL·INTO·DB 링크 차단. 함수 호출 허용 여부는 Python 쪽(sqlguard)에서 판정한다.
# 응답 파일에는 조회 행 값이 들어간다 — 호출자(parity.py)가 임시 작업 폴더에만 두고 실행 끝에 지운다.
param([Parameter(Mandatory = $true)][string]$Request, [Parameter(Mandatory = $true)][string]$Out, [switch]$CheckOnly)
$ErrorActionPreference = 'Stop'
$inv = [Globalization.CultureInfo]::InvariantCulture

function Get-ScrubbedSql([string]$sql) {
  $sb = New-Object System.Text.StringBuilder
  $i = 0; $n = $sql.Length
  while ($i -lt $n) {
    $c = $sql[$i]
    if ($c -eq '-' -and $i + 1 -lt $n -and $sql[$i + 1] -eq '-') {
      $j = $sql.IndexOf("`n", $i); if ($j -lt 0) { $i = $n } else { $i = $j }; [void]$sb.Append(' '); continue
    }
    if ($c -eq '/' -and $i + 1 -lt $n -and $sql[$i + 1] -eq '*') {
      $j = $sql.IndexOf('*/', $i + 2); if ($j -lt 0) { throw 'BLOCK: 닫히지 않은 주석' }; $i = $j + 2; [void]$sb.Append(' '); continue
    }
    if ($c -eq "'") {
      $j = $i + 1
      while ($true) {
        if ($j -ge $n) { throw 'BLOCK: 닫히지 않은 문자열' }
        if ($sql[$j] -eq "'") { if ($j + 1 -lt $n -and $sql[$j + 1] -eq "'") { $j += 2; continue }; break }
        $j++
      }
      $i = $j + 1; [void]$sb.Append("''"); continue
    }
    if ($c -eq '"') {
      $j = $sql.IndexOf('"', $i + 1); if ($j -lt 0) { throw 'BLOCK: 닫히지 않은 따옴표 식별자' }; $i = $j + 1; [void]$sb.Append('qid_'); continue
    }
    [void]$sb.Append($c); $i++
  }
  return $sb.ToString()
}

function Assert-ReadOnlySql([string]$sql) {
  $s = (Get-ScrubbedSql $sql).Trim()
  if ($s.EndsWith(';')) { $s = $s.Substring(0, $s.Length - 1) }
  if ($s.Contains(';')) { throw 'BLOCK: 여러 문장(;)' }
  $low = $s.ToLowerInvariant()
  if ($low -notmatch '^\s*\(*\s*(select|with)\b') { throw 'BLOCK: SELECT/WITH 이외 문장' }
  $words = 'insert','update','delete','merge','upsert','create','alter','drop','truncate','rename','purge','flashback',
           'grant','revoke','audit','noaudit','analyze','commit','rollback','savepoint','exec','execute','call','begin',
           'declare','nextval','currval','into','nowait'
  foreach ($w in $words) { if ($low -match "(?<![\w`$#])$w(?![\w`$#])") { throw "BLOCK: 금지 키워드 $($w.ToUpper())" } }
  if ($low -match '(?<![\w$#])for\s+update(?![\w$#])') { throw 'BLOCK: FOR UPDATE' }
  if ($low -match '(?<![\w$#])lock\s+table(?![\w$#])') { throw 'BLOCK: LOCK TABLE' }
  if ($low -match '(?<![\w$#])with\s+(function|procedure)(?![\w$#])') { throw 'BLOCK: WITH FUNCTION/PROCEDURE' }
  if ($s -match '[\w$#]@[A-Za-z_]') { throw 'BLOCK: DB 링크(@)' }
}

function ConvertTo-JStr($v) {
  if ($null -eq $v) { return 'null' }
  $s = [string]$v
  $sb = New-Object System.Text.StringBuilder
  [void]$sb.Append('"')
  foreach ($ch in $s.ToCharArray()) {
    switch ($ch) {
      '"' { [void]$sb.Append('\"') }
      '\' { [void]$sb.Append('\\') }
      "`n" { [void]$sb.Append('\n') }
      "`r" { [void]$sb.Append('\r') }
      "`t" { [void]$sb.Append('\t') }
      default { if ([int]$ch -lt 32) { [void]$sb.Append(('\u{0:x4}' -f [int]$ch)) } else { [void]$sb.Append($ch) } }
    }
  }
  [void]$sb.Append('"')
  return $sb.ToString()
}

function Protect-Message([string]$m) {
  # 오류 메시지에 값이 섞이지 않게 따옴표 부분을 가린다
  $m = [regex]::Replace($m, "'[^']*'", "'<masked>'")
  $m = [regex]::Replace($m, '"[^"]*"', '"<?>"')
  return ($m -split "`r?`n")[0]
}

function Get-Kind([type]$t) {
  if ($t -eq [string]) { return 'string' }
  if ($t -eq [datetime]) { return 'datetime' }
  if ($t -eq [byte[]]) { return 'binary' }
  if (@([decimal], [double], [single], [int16], [int32], [int64], [byte], [uint16], [uint32], [uint64]) -contains $t) { return 'number' }
  return 'other'
}

function Format-Val($v) {
  if ($v -is [DBNull] -or $null -eq $v) { return $null }
  if ($v -is [datetime]) { return $v.ToString('yyyy-MM-dd HH:mm:ss.fffffff', $inv) }
  if ($v -is [decimal] -or $v -is [double] -or $v -is [single]) { return $v.ToString($inv) }
  if ($v -is [byte[]]) { return [Convert]::ToBase64String($v) }
  return [string]$v
}

$req = Get-Content -Raw -Encoding UTF8 $Request | ConvertFrom-Json
$buf = New-Object System.Text.StringBuilder

if ($CheckOnly) {
  [void]$buf.Append('{"results":[')
  $first = $true
  foreach ($q in $req.queries) {
    if (-not $first) { [void]$buf.Append(',') }; $first = $false
    $verdict = 'ALLOW'
    try { Assert-ReadOnlySql $q.sql } catch { $verdict = $_.Exception.Message }
    [void]$buf.Append('{"id":' + (ConvertTo-JStr $q.id) + ',"verdict":' + (ConvertTo-JStr $verdict) + '}')
  }
  [void]$buf.Append(']}')
  [IO.File]::WriteAllText($Out, $buf.ToString(), (New-Object Text.UTF8Encoding $false))
  exit 0
}

# 실행 전에 전부 검사한다 — 하나라도 막히면 접속하지 않는다
foreach ($q in $req.queries) { Assert-ReadOnlySql $q.sql }
foreach ($name in 'TB_SERVER', 'TB_PORT', 'TB_DB', 'TB_UID', 'TB_PWD') {
  if (-not [Environment]::GetEnvironmentVariable($name)) { throw "환경변수 $name 없음" }
}
if ([IntPtr]::Size -ne 4) { throw '32비트 PowerShell(SysWOW64)에서 실행해야 한다(Tibero ODBC 드라이버는 32비트)' }
$drv = (Get-OdbcDriver -Platform '32-bit' | Where-Object { $_.Name -match 'tibero' } | Select-Object -First 1).Name
if (-not $drv) { throw 'Tibero 32비트 ODBC 드라이버 없음' }
$cs = "Driver={$drv};SERVER=$env:TB_SERVER;PORT=$env:TB_PORT;DB=$env:TB_DB;UID=$env:TB_UID;PWD=$env:TB_PWD;"
$cn = New-Object System.Data.Odbc.OdbcConnection $cs
$cs = $null
$cn.Open()
try {
  [void]$buf.Append('{"engine":' + (ConvertTo-JStr ("Tibero ODBC " + $drv)) + ',"results":[')
  $first = $true
  foreach ($q in $req.queries) {
    if (-not $first) { [void]$buf.Append(',') }; $first = $false
    [void]$buf.Append('{"id":' + (ConvertTo-JStr $q.id))
    try {
      $cmd = $cn.CreateCommand()
      $cmd.CommandText = $q.sql
      $cmd.CommandTimeout = 120
      foreach ($p in @($q.params)) {
        if ($null -eq $p) { continue }
        $op = New-Object System.Data.Odbc.OdbcParameter
        $t = [string]$p.type
        if ($null -eq $p.value -or $t -eq 'null') { $op.OdbcType = [System.Data.Odbc.OdbcType]::VarChar; $op.Value = [DBNull]::Value }
        elseif ($t -eq 'number') { $op.OdbcType = [System.Data.Odbc.OdbcType]::Decimal; $op.Value = [decimal]::Parse([string]$p.value, $inv) }
        elseif ($t -eq 'date') { $op.OdbcType = [System.Data.Odbc.OdbcType]::Date; $op.Value = [datetime]::ParseExact(([string]$p.value).Substring(0, 10), 'yyyy-MM-dd', $inv) }
        elseif ($t -eq 'timestamp') { $op.OdbcType = [System.Data.Odbc.OdbcType]::DateTime; $op.Value = [datetime]::Parse([string]$p.value, $inv) }
        else { $op.OdbcType = [System.Data.Odbc.OdbcType]::VarChar; $op.Value = [string]$p.value }
        [void]$cmd.Parameters.Add($op)
      }
      $rd = $cmd.ExecuteReader()
      try {
        $n = $rd.FieldCount
        $schema = $rd.GetSchemaTable()
        [void]$buf.Append(',"columns":[')
        for ($k = 0; $k -lt $n; $k++) {
          if ($k) { [void]$buf.Append(',') }
          $row = $schema.Rows[$k]
          $ft = $rd.GetFieldType($k)
          [void]$buf.Append('{"name":' + (ConvertTo-JStr $rd.GetName($k)) + ',"native":' + (ConvertTo-JStr $rd.GetDataTypeName($k)) +
            ',"kind":' + (ConvertTo-JStr (Get-Kind $ft)) + ',"size":' + (ConvertTo-JStr $row['ColumnSize']) +
            ',"precision":' + (ConvertTo-JStr $row['NumericPrecision']) + ',"scale":' + (ConvertTo-JStr $row['NumericScale']) + '}')
        }
        [void]$buf.Append('],"rows":[')
        $cnt = 0; $trunc = $false; $max = [int]$q.max_rows
        while ($rd.Read()) {
          if ($cnt -ge $max) { $trunc = $true; break }
          if ($cnt) { [void]$buf.Append(',') }
          [void]$buf.Append('[')
          for ($k = 0; $k -lt $n; $k++) {
            if ($k) { [void]$buf.Append(',') }
            [void]$buf.Append((ConvertTo-JStr (Format-Val $rd.GetValue($k))))
          }
          [void]$buf.Append(']')
          $cnt++
        }
        [void]$buf.Append('],"truncated":' + ($(if ($trunc) { 'true' } else { 'false' })))
      } finally { $rd.Close() }
    } catch {
      [void]$buf.Append(',"error":' + (ConvertTo-JStr (Protect-Message $_.Exception.Message)))
    }
    [void]$buf.Append('}')
  }
  [void]$buf.Append(']}')
} finally { $cn.Close() }
[IO.File]::WriteAllText($Out, $buf.ToString(), (New-Object Text.UTF8Encoding $false))
