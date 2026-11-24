<#
REGULON ERP - PostgreSQL veritabani kurulumu

Yapilanlar:
  1. Uygulama rolu (varsayilan: regulon_app) yoksa olusturulur
  2. Veritabani (varsayilan: regulon) bu role ait olarak olusturulur
  3. 01_schema.sql ve 02_seed_data.sql uygulama rolu ile yuklenir
  4. 03_verify.sql ile tutarlilik kontrolleri calistirilir

Kullanim (PowerShell):
  powershell -ExecutionPolicy Bypass -File .\kurulum.ps1
  powershell -ExecutionPolicy Bypass -File .\kurulum.ps1 -Port 5432 -Database regulon -Yeniden
    -Yeniden : ayni isimde veritabani varsa SILIP yeniden olusturur
#>
param(
    [string]$PgHost = "localhost",
    [int]$Port = 5432,
    [string]$SuperUser = "postgres",
    [string]$Database = "regulon",
    [string]$AppUser = "regulon_app",
    [string]$PgBin = "C:\Program Files\PostgreSQL\18\bin",
    [switch]$Yeniden,
    [switch]$Kontrolsuz,
    [string]$SuperPassword,   # verilmezse guvenli sekilde sorulur
    [string]$AppPassword      # verilmezse sorulur (bos birakilamaz)
)
$ErrorActionPreference = "Stop"
$dir = Split-Path -Parent $MyInvocation.MyCommand.Path
$psql = Join-Path $PgBin "psql.exe"
if (-not (Test-Path $psql)) { throw "psql bulunamadi: $psql  (-PgBin parametresiyle PostgreSQL bin klasorunu verin)" }
$env:PGCLIENTENCODING = "UTF8"
[Console]::OutputEncoding = [Text.Encoding]::UTF8

function Read-Plain([string]$prompt) {
    $secure = Read-Host -AsSecureString $prompt
    $ptr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
    try { [Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr) } finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr) }
}
function Invoke-Psql([string]$user, [string]$password, [string]$db, [string[]]$extra) {
    $env:PGPASSWORD = $password
    try {
        & $psql -h $PgHost -p $Port -U $user -d $db -v ON_ERROR_STOP=1 -q @extra
        if ($LASTEXITCODE -ne 0) { throw "psql hata kodu $LASTEXITCODE" }
    } finally { Remove-Item Env:PGPASSWORD -ErrorAction SilentlyContinue }
}

$superPw = if ($PSBoundParameters.ContainsKey('SuperPassword')) { $SuperPassword } else { Read-Plain "'$SuperUser' kullanicisinin parolasi" }
$appPw = if ($PSBoundParameters.ContainsKey('AppPassword')) { $AppPassword } else { Read-Plain "'$AppUser' icin parola (bos birakilamaz)" }
if ([string]::IsNullOrEmpty($appPw)) { throw "Uygulama rolu icin parola gerekli." }
$appPwSql = $appPw.Replace("'", "''")

Write-Host "`n[1/4] Rol ve veritabani hazirlaniyor..." -ForegroundColor Cyan
$exists = & {
    $env:PGPASSWORD = $superPw
    try { & $psql -h $PgHost -p $Port -U $SuperUser -d postgres -tAc "SELECT 1 FROM pg_database WHERE datname = '$Database'" }
    finally { Remove-Item Env:PGPASSWORD -ErrorAction SilentlyContinue }
}
if ($LASTEXITCODE -ne 0) { throw "PostgreSQL'e baglanilamadi (parola / port kontrol edin)." }
if ($exists -eq "1") {
    if (-not $Yeniden) { throw "'$Database' veritabani zaten var. Silip yeniden kurmak icin -Yeniden parametresini kullanin." }
    Invoke-Psql $SuperUser $superPw "postgres" @("-c", "DROP DATABASE `"$Database`" WITH (FORCE);")
}
Invoke-Psql $SuperUser $superPw "postgres" @("-c", @"
DO `$`$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = '$AppUser') THEN
    CREATE ROLE "$AppUser" LOGIN PASSWORD '$appPwSql';
  ELSE
    ALTER ROLE "$AppUser" LOGIN PASSWORD '$appPwSql';
  END IF;
END `$`$;
"@)
Invoke-Psql $SuperUser $superPw "postgres" @("-c", "CREATE DATABASE `"$Database`" OWNER `"$AppUser`" ENCODING 'UTF8' TEMPLATE template0;")

Write-Host "[2/4] Sema yukleniyor (01_schema.sql)..." -ForegroundColor Cyan
Invoke-Psql $AppUser $appPw $Database @("-f", (Join-Path $dir "01_schema.sql"))

Write-Host "[3/4] Demo verisi yukleniyor (02_seed_data.sql, ~1.4M satir)..." -ForegroundColor Cyan
$sw = [Diagnostics.Stopwatch]::StartNew()
Invoke-Psql $AppUser $appPw $Database @("-f", (Join-Path $dir "02_seed_data.sql"))
Write-Host ("      tamamlandi ({0:N0} sn)" -f $sw.Elapsed.TotalSeconds)

if (-not $Kontrolsuz) {
    Write-Host "[4/4] Tutarlilik kontrolleri (03_verify.sql)..." -ForegroundColor Cyan
    $env:PGPASSWORD = $appPw
    try { & $psql -h $PgHost -p $Port -U $AppUser -d $Database -f (Join-Path $dir "03_verify.sql") }
    finally { Remove-Item Env:PGPASSWORD -ErrorAction SilentlyContinue }
}

Write-Host "`nKurulum bitti." -ForegroundColor Green
Write-Host "JDBC URL : jdbc:postgresql://${PgHost}:${Port}/${Database}?stringtype=unspecified"
Write-Host "DB kullanici: $AppUser"
Write-Host "Uygulama giris: admin / <DEMO_PASSWORD>  (diger demo kullanicilar README.md icinde)"
