# Dump Postgres (Neon) via Docker — không cần cài pg_dump trên Windows.
# Chạy từ thư mục hbsisms-api:
#   powershell -ExecutionPolicy Bypass -File .\deploy\dump-from-neon.ps1
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$envFile = Join-Path $root ".env"
$outDir = Join-Path $PSScriptRoot "out"
$outFile = Join-Path $outDir "hbsisms.dump"

if (-not (Test-Path $envFile)) {
  throw "Missing $envFile"
}

$vars = @{}
Get-Content $envFile | ForEach-Object {
  $line = $_.Trim()
  if (-not $line -or $line.StartsWith("#")) { return }
  $i = $line.IndexOf("=")
  if ($i -lt 1) { return }
  $vars[$line.Substring(0, $i).Trim()] = $line.Substring($i + 1).Trim()
}

$dbUrl = $vars["DB_URL"]
$user = $vars["DB_USERNAME"]
$pass = $vars["DB_PASSWORD"]
if (-not $dbUrl -or -not $user -or -not $pass) {
  throw "DB_URL / DB_USERNAME / DB_PASSWORD missing in .env"
}

if ($dbUrl -notmatch '^jdbc:postgresql://([^/:?]+)(?::(\d+))?/([^?]+)(\?.*)?$') {
  throw "Unsupported DB_URL format"
}
$hostName = $Matches[1]
$port = if ($Matches[2]) { $Matches[2] } else { "5432" }
$dbName = $Matches[3]

New-Item -ItemType Directory -Force -Path $outDir | Out-Null
if (Test-Path $outFile) { Remove-Item $outFile -Force }

# Neon hiện Postgres 18 — pg_dump phải >= version server.
$pgImage = "postgres:18-alpine"
Write-Host "Dumping $dbName @ ${hostName}:${port} -> $outFile ($pgImage)"
docker run --rm `
  -e "PGPASSWORD=$pass" `
  -v "${outDir}:/out" `
  $pgImage `
  pg_dump -h $hostName -p $port -U $user -d $dbName -Fc --no-owner --no-acl -f /out/hbsisms.dump
if ($LASTEXITCODE -ne 0) {
  throw "pg_dump failed (exit $LASTEXITCODE)"
}

if (-not (Test-Path $outFile) -or (Get-Item $outFile).Length -lt 1024) {
  throw "Dump failed — file missing or too small"
}
$sizeMb = [math]::Round((Get-Item $outFile).Length / 1MB, 2)
Write-Host "OK: $outFile ($sizeMb MB)"
Write-Host "Next: copy dump + compose to VPS (see deploy steps in chat)."
