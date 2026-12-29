# Builds the Windows installer dist/Regulon-Setup.exe (bundled Java runtime; users need no JDK).
# Installs per user (no admin) into %LOCALAPPDATA%\Regulon Desktop; data stays separately in %LOCALAPPDATA%\Regulon.
# A nested --install-dir (e.g. Programs\Regulon) fails WiX validation ICE64, so keep it a single folder name.
# Requires JDK 21 (jpackage) and WiX Toolset 3.x (candle/light): portable copies under .tools are used when present.
param([string]$Version = '1.3.0')
$ErrorActionPreference = 'Stop'
$projectRoot = $PSScriptRoot
$portableJdk = Join-Path $projectRoot '.tools/java21/jdk-21.0.13+9'
if (Test-Path -LiteralPath $portableJdk) { $env:JAVA_HOME = $portableJdk }
if (-not $env:JAVA_HOME) { throw 'JDK 21 kurun ve JAVA_HOME tanimlayin.' }
$jpackage = Join-Path $env:JAVA_HOME 'bin/jpackage.exe'
$portableMaven = Get-ChildItem -Path (Join-Path $projectRoot '.tools') -Filter 'apache-maven-*' -Directory -ErrorAction SilentlyContinue | Select-Object -First 1
if ($portableMaven) { $maven = Join-Path $portableMaven.FullName 'bin/mvn.cmd' }
else { $maven = (Get-Command mvn.cmd -ErrorAction Stop).Source }
$portableWix = Join-Path $projectRoot '.tools/wix314'
if (Test-Path -LiteralPath (Join-Path $portableWix 'candle.exe')) { $env:PATH = "$portableWix;$env:PATH" }
if (-not (Get-Command candle.exe -ErrorAction SilentlyContinue)) { throw 'WiX Toolset 3.x bulunamadi (.tools/wix314 veya PATH).' }
$repo = '-Dmaven.repo.local=' + (Join-Path $projectRoot '.m2/repository')
$dist = Join-Path $projectRoot 'dist'
Push-Location $projectRoot
try {
    $output = '-Dbuild.output=target/package' # not target/classes, which an open IDE rewrites during the build
    & $maven -B -ntp $repo $output clean install -DskipTests
    if ($LASTEXITCODE -ne 0) { throw 'Backend paketi olusturulamadi.' }
    & $maven -B -ntp -f desktop/pom.xml $repo $output clean package -DskipTests
    if ($LASTEXITCODE -ne 0) { throw 'Masaustu paketi olusturulamadi.' }
    $libs = Join-Path $projectRoot 'desktop/target/package/libs'
    $mainJar = Get-ChildItem (Join-Path $projectRoot 'desktop/target/package') -Filter 'regulon-desktop-*.jar' | Select-Object -First 1
    Copy-Item $mainJar.FullName $libs
    # Trimmed runtime: modules reported by `jdeps --print-module-deps` over target/libs (java.management and
    # java.security.jgss come from the PostgreSQL driver and HikariCP), plus what jdeps cannot see: locale data (en/tr),
    # extra charsets for Turkish Windows and jdk.crypto.ec, without which a PostgreSQL server with TLS cannot be reached.
    # Re-run jdeps when adding libraries.
    $modules = 'java.base,java.desktop,java.net.http,java.management,java.naming,java.prefs,java.security.jgss,java.sql,jdk.jfr,jdk.unsupported,jdk.localedata,jdk.charsets,jdk.crypto.ec'
    $jlinkOptions = '--strip-native-commands --strip-debug --no-man-pages --no-header-files --include-locales=en,tr'
    New-Item -ItemType Directory -Force $dist | Out-Null
    Get-ChildItem $dist -Filter 'Regulon*.exe' | Remove-Item -Force
    & $jpackage --type exe --dest $dist `
        --name Regulon --app-version $Version --vendor Regulon `
        --description 'REGULON - Textile Production Management' `
        --icon (Join-Path $projectRoot 'desktop/packaging/regulon.ico') `
        --input $libs --main-jar $mainJar.Name --main-class com.regulon.desktop.Launcher `
        --java-options '-Dfile.encoding=UTF-8' `
        --add-modules $modules --jlink-options $jlinkOptions `
        --win-per-user-install --install-dir 'Regulon Desktop' `
        --win-menu --win-menu-group Regulon --win-shortcut --win-shortcut-prompt `
        --win-upgrade-uuid 5d14430e-96b9-4523-8f3a-91dd044e0118
    if ($LASTEXITCODE -ne 0) { throw 'Kurulum dosyasi olusturulamadi.' }
    # Stable file name so the website can always link to the same URL.
    Move-Item -Force (Join-Path $dist "Regulon-$Version.exe") (Join-Path $dist 'Regulon-Setup.exe')
    Write-Host "Kurulum dosyasi hazir: $(Join-Path $dist 'Regulon-Setup.exe')"
} finally { Pop-Location }
