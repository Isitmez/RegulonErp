param(
    [switch]$SkipTests
)
$ErrorActionPreference = 'Stop'
$projectRoot = $PSScriptRoot

# 1. Resolve JAVA_HOME (JDK 21 with jpackage)
$portableJdk = Join-Path $projectRoot '.tools/java21/jdk-21.0.13+9'
$adoptiumJdk = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.11.10-hotspot'
if (Test-Path -LiteralPath $portableJdk) {
    $env:JAVA_HOME = $portableJdk
} elseif ((-not $env:JAVA_HOME) -and (Test-Path -LiteralPath $adoptiumJdk)) {
    $env:JAVA_HOME = $adoptiumJdk
}
if (-not $env:JAVA_HOME) {
    throw 'JDK 21 kurun ve JAVA_HOME tanimlayin.'
}
$jpackage = Join-Path $env:JAVA_HOME 'bin/jpackage.exe'
if (-not (Test-Path -LiteralPath $jpackage)) {
    throw "jpackage.exe bulunamadi: $jpackage"
}

# 2. Resolve Maven executable
$mavenCmd = Get-Command mvn.cmd -ErrorAction SilentlyContinue
if ($mavenCmd) {
    $maven = $mavenCmd.Source
} elseif (Test-Path -LiteralPath 'C:\maven\apache-maven-3.10.1\bin\mvn.cmd') {
    $maven = 'C:\maven\apache-maven-3.10.1\bin\mvn.cmd'
} else {
    throw 'Maven (mvn.cmd) bulunamadi.'
}

$m2Repo = Join-Path $projectRoot '.m2/repository'
$repoArg = "-Dmaven.repo.local=$m2Repo"
$testArg = if ($SkipTests) { '-DskipTests' } else { '-DskipTests=false' }

Push-Location $projectRoot
try {
    Write-Host '==> [1/4] REGULON Backend derleniyor ve paketleniyor...' -ForegroundColor Cyan
    & $maven -B -ntp $repoArg install $testArg
    if ($LASTEXITCODE -ne 0) { throw 'Backend derlemesi basarisiz oldu.' }

    Write-Host '==> [2/4] REGULON Desktop derleniyor ve paketleniyor...' -ForegroundColor Cyan
    & $maven -B -ntp -f desktop/pom.xml $repoArg package $testArg
    if ($LASTEXITCODE -ne 0) { throw 'Desktop derlemesi basarisiz oldu.' }

    Write-Host '==> [3/4] Calisma zamani JAR bagimliliklari toplaniyor...' -ForegroundColor Cyan
    $releaseInput = Join-Path $projectRoot 'target/release-input'
    if (Test-Path -LiteralPath $releaseInput) {
        Remove-Item -LiteralPath $releaseInput -Recurse -Force
    }
    New-Item -ItemType Directory -Path $releaseInput -Force | Out-Null

    $requiredJars = @(
        (Join-Path $projectRoot 'desktop/target/regulon-desktop-0.1.0-SNAPSHOT.jar'),
        (Join-Path $projectRoot 'target/regulon-backend-0.1.0-SNAPSHOT.jar'),
        (Join-Path $m2Repo 'org/xerial/sqlite-jdbc/3.54.1.0/sqlite-jdbc-3.54.1.0.jar'),
        (Join-Path $m2Repo 'org/slf4j/slf4j-api/2.0.20/slf4j-api-2.0.20.jar'),
        (Join-Path $m2Repo 'ch/qos/logback/logback-classic/1.6.6/logback-classic-1.6.6.jar'),
        (Join-Path $m2Repo 'ch/qos/logback/logback-core/1.6.6/logback-core-1.6.6.jar'),
        (Join-Path $m2Repo 'org/openjfx/javafx-base/21.0.9/javafx-base-21.0.9.jar'),
        (Join-Path $m2Repo 'org/openjfx/javafx-base/21.0.9/javafx-base-21.0.9-win.jar'),
        (Join-Path $m2Repo 'org/openjfx/javafx-graphics/21.0.9/javafx-graphics-21.0.9.jar'),
        (Join-Path $m2Repo 'org/openjfx/javafx-graphics/21.0.9/javafx-graphics-21.0.9-win.jar'),
        (Join-Path $m2Repo 'org/openjfx/javafx-controls/21.0.9/javafx-controls-21.0.9.jar'),
        (Join-Path $m2Repo 'org/openjfx/javafx-controls/21.0.9/javafx-controls-21.0.9-win.jar')
    )
    foreach ($jar in $requiredJars) {
        if (-not (Test-Path -LiteralPath $jar)) {
            throw "Gerekli bagimlilik JAR dosyasi bulunamadi: $jar"
        }
        Copy-Item -LiteralPath $jar -Destination $releaseInput -Force
    }

    Write-Host '==> [4/4] jpackage ile bagimsiz Windows uygulama paketi (RegulonERP.exe) uretiliyor...' -ForegroundColor Cyan
    $distDir = Join-Path $projectRoot 'dist'
    if (Test-Path -LiteralPath $distDir) {
        Remove-Item -LiteralPath $distDir -Recurse -Force
    }
    New-Item -ItemType Directory -Path $distDir -Force | Out-Null

    & $jpackage `
        --type app-image `
        --dest $distDir `
        --input $releaseInput `
        --name 'RegulonERP' `
        --main-jar 'regulon-desktop-0.1.0-SNAPSHOT.jar' `
        --main-class 'com.regulon.desktop.DesktopLauncher' `
        --app-version '0.1.0' `
        --vendor 'REGULON' `
        --description 'REGULON Textile Production Management ERP' `
        --java-options '-Dfile.encoding=UTF-8'
    if ($LASTEXITCODE -ne 0) { throw 'jpackage paketlemesi basarisiz oldu.' }

    $exePath = Join-Path $distDir 'RegulonERP/RegulonERP.exe'
    if (-not (Test-Path -LiteralPath $exePath)) {
        throw "Uygulama calistirilabilir dosyasi olusturulamadi: $exePath"
    }

    $zipPath = Join-Path $distDir 'RegulonERP-win-x64.zip'
    Compress-Archive -Path (Join-Path $distDir 'RegulonERP') -DestinationPath $zipPath -Force

    Write-Host ''
    Write-Host 'Bagimsiz dagitim paketi basariyla olusturuldu:' -ForegroundColor Green
    Write-Host "  Uygulama : $exePath"
    Write-Host "  ZIP Arsiv: $zipPath"
} finally {
    Pop-Location
}
