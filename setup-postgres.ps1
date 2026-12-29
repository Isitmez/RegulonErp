# Prepares a PostgreSQL that is installed on Windows (no Docker) for Regulon: starts the service, makes it start with
# Windows, and creates the 'regulon' user and database. Safe to run again: existing Regulon data is kept.
# ASCII only: Windows PowerShell 5.1 reads files without a BOM as ANSI.
$ErrorActionPreference = 'Stop'

$identity = [Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()
if (-not $identity.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    Write-Host 'Servisi baslatmak icin yonetici izni gerekiyor. Acilan pencerede devam edin.'
    try { Start-Process powershell.exe -Verb RunAs -ArgumentList "-NoProfile -NoExit -ExecutionPolicy Bypass -File `"$PSCommandPath`"" }
    catch { Write-Warning 'Yonetici izni verilmedi; hicbir sey degistirilmedi.' }
    return
}

function Read-Password([string]$Prompt) {
    $secure = Read-Host $Prompt -AsSecureString
    return [Net.NetworkCredential]::new('', $secure).Password
}

# Runs SQL from standard input, so no password appears on a command line. Returns the output lines.
function Invoke-Sql([string]$User, [string]$Password, [string]$Database, [string]$Sql) {
    # psql reads the variable in the Windows code page, but the server keeps passwords as UTF-8.
    $env:PGPASSWORD = [Text.Encoding]::Default.GetString([Text.Encoding]::UTF8.GetBytes($Password))
    $OutputEncoding = [Text.Encoding]::ASCII
    $ErrorActionPreference = 'Continue' # psql writes to stderr; 'Stop' would abort on the first line
    $output = $Sql | & $psql -X -q -A -t -w -v ON_ERROR_STOP=1 -h 127.0.0.1 -p $port -U $User -d $Database 2>&1 | ForEach-Object { "$_" }
    if ($LASTEXITCODE -ne 0) { throw "PostgreSQL ($User): $($output -join ' ')" }
    return $output
}

# The EnterpriseDB installer registers every installation here.
$installation = Get-ChildItem 'HKLM:\SOFTWARE\PostgreSQL\Installations' -ErrorAction SilentlyContinue |
    Get-ItemProperty | Where-Object { [int]($_.Version -replace '\D.*') -ge 16 } |
    Sort-Object { [int]($_.Version -replace '\D.*') } | Select-Object -Last 1
if (-not $installation) { throw 'PostgreSQL 16 veya ustu bulunamadi. https://www.postgresql.org/download/windows/ adresinden kurun.' }
$serviceName = $installation.'Service ID'
$dataDirectory = $installation.'Data Directory'
$psql = Join-Path $installation.'Base Directory' 'bin\psql.exe'
Write-Host "PostgreSQL $($installation.Version) bulundu ($serviceName)."
if (-not (Test-Path (Join-Path $dataDirectory 'PG_VERSION'))) {
    throw 'PostgreSQL kurulumu yarim kalmis. Kaldirip yeniden kurun; Locale olarak en-US secin.'
}

Set-Service $serviceName -StartupType Automatic
try {
    if ((Get-Service $serviceName).Status -ne 'Running') { Start-Service $serviceName }
    # Lines 1 and 4 of postmaster.pid: the running server's process and the port it really uses.
    $postmaster, $null, $null, $port = Get-Content (Join-Path $dataDirectory 'postmaster.pid') -TotalCount 4
} catch { throw "Servis baslatilamadi: $($_.Exception.Message) Port baska bir programda (or. Docker) kullaniliyor olabilir. Gunluk: $(Join-Path $dataDirectory 'log')" }
# Windows lets two programs share a port on different addresses; psql and Regulon could then reach different servers.
$other = Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue |
    Where-Object { $_.OwningProcess -ne $postmaster } | Select-Object -First 1
if ($other) {
    throw "Port $port ayni anda baska bir programda da acik: $((Get-Process -Id $other.OwningProcess).ProcessName) (or. Docker). Onu durdurun, 'Restart-Service $serviceName' yazin ve betigi yeniden calistirin."
}
Write-Host "Servis calisiyor (port $port) ve Windows ile birlikte baslayacak."

# The user's own PG* variables (PGHOSTADDR, PGSSLMODE, PGOPTIONS...) would change what psql does.
$saved = @(Get-Item Env:PG*)
Remove-Item Env:PG*
try {
    # One code page for psql, the server's (Turkish) messages and PowerShell.
    $env:PGCLIENTENCODING = 'auto'
    [Console]::InputEncoding = [Console]::OutputEncoding = [Text.Encoding]::Default
    $admin = $installation.'Super User'
    $adminPassword = Read-Password "PostgreSQL kurulurken belirlenen '$admin' sifresi"
    try { [void](Invoke-Sql $admin $adminPassword 'postgres' 'SELECT 1') }
    catch { throw "'$admin' olarak baglanilamadi. Sifre yanlissa betigi yeniden calistirin. $($_.Exception.Message)" }
    if ((Invoke-Sql $admin $adminPassword 'postgres' "SELECT 'var' FROM pg_roles WHERE rolname = 'regulon'") -contains 'var') {
        Write-Warning "'regulon' kullanicisi zaten var; sifresi simdi degisecek (veriler kalir). Vazgecmek icin Ctrl+C."
    }

    do {
        $appPassword = Read-Password "Regulon veritabani icin yeni bir sifre (bos birakirsaniz: regulon)"
        if (-not $appPassword) { $appPassword = 'regulon'; break }
        $valid = $appPassword -cmatch '^[!-~]+$'
        if (-not $valid) { Write-Warning 'Yalnizca Ingilizce harf, rakam ve isaret kullanin (bosluk ve Turkce harf olmaz).'; continue }
        $same = (Read-Password 'Sifreyi tekrar yazin') -ceq $appPassword
        if (-not $same) { Write-Warning 'Sifreler ayni degil.' }
    } until ($valid -and $same)

    # ICU en-US: sorting and upper/lower case work as on the Docker server, whatever the language of this Windows.
    # The log settings keep the new password out of the server log.
    $env:REGULON_NEW_PASSWORD = $appPassword
    [void](Invoke-Sql $admin $adminPassword 'postgres' @'
\getenv pw REGULON_NEW_PASSWORD
SET log_statement = 'none';
SET log_min_duration_statement = -1;
SET log_min_duration_sample = -1;
SET log_transaction_sample_rate = 0;
SET log_min_error_statement = 'panic';
SELECT 'CREATE ROLE regulon' WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'regulon') \gexec
ALTER ROLE regulon LOGIN PASSWORD :'pw';
SELECT 'CREATE DATABASE regulon OWNER regulon TEMPLATE template0 ENCODING ''UTF8'' LOCALE_PROVIDER icu ICU_LOCALE ''en-US'''
 WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = 'regulon') \gexec
'@)

    # The same rights the application needs, checked as the application's own user; nothing stays behind.
    $unsuitable = "Var olan 'regulon' veritabani kullanilamiyor (sahibi veya dil ayari farkli). pgAdmin'de adini degistirip betigi yeniden calistirin."
    try { $check = Invoke-Sql 'regulon' $appPassword 'regulon' @'
BEGIN;
CREATE EXTENSION IF NOT EXISTS citext WITH SCHEMA public;
CREATE SCHEMA setup_check;
SELECT 'I'::public.citext = 'i'::public.citext AND current_setting('server_encoding') = 'UTF8';
ROLLBACK;
'@ } catch { throw "$unsuitable $($_.Exception.Message)" }
    if ($check -notcontains 't') { throw $unsuitable } # -notcontains: notices are in the output too

    Write-Host ''
    Write-Host 'Hazir. Regulon giris ekraninda Server... dugmesine basip sunlari girin:' -ForegroundColor Green
    Write-Host '  Server address : localhost'
    Write-Host "  Port           : $port"
    Write-Host '  Database       : regulon'
    Write-Host '  User name      : regulon'
    Write-Host '  Password       : az once belirlediginiz sifre (bos biraktiysaniz: regulon)'
    Write-Host '"Default server on this computer" kutusunu isaretlemeyin; o secenek Docker icindir.'
} finally {
    Remove-Item Env:PG*
    $saved | ForEach-Object { Set-Item "Env:$($_.Name)" $_.Value }
    Remove-Item Env:REGULON_NEW_PASSWORD -ErrorAction SilentlyContinue
    Remove-Variable adminPassword, appPassword -ErrorAction SilentlyContinue # the window stays open
}
