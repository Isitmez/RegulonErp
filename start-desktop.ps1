param([string]$Database)
$ErrorActionPreference = 'Stop'
$projectRoot = $PSScriptRoot
$portableJdk = Join-Path $projectRoot '.tools/java21/jdk-21.0.13+9'
if (Test-Path -LiteralPath $portableJdk) { $env:JAVA_HOME = $portableJdk }
if (-not $env:JAVA_HOME) { throw 'JDK 21 kurun ve JAVA_HOME tanimlayin.' }
$portableMaven = Get-ChildItem -Path (Join-Path $projectRoot '.tools') -Filter 'apache-maven-*' -Directory -ErrorAction SilentlyContinue | Select-Object -First 1
if ($portableMaven) { $maven = Join-Path $portableMaven.FullName 'bin/mvn.cmd' }
else { $maven = (Get-Command mvn.cmd -ErrorAction Stop).Source }
$repo = '-Dmaven.repo.local=' + (Join-Path $projectRoot '.m2/repository')
$previousDatabase = $env:REGULON_DATABASE
Push-Location $projectRoot
try {
    # PostgreSQL: start the local Docker database (docker-compose.yml) unless another server is configured.
    if (-not $env:REGULON_SERVER_URL -and -not $env:REGULON_DB_URL) {
        if (Get-Command docker -ErrorAction SilentlyContinue) {
            & docker compose up -d --wait
            if ($LASTEXITCODE -ne 0) { throw 'PostgreSQL baslatilamadi. Docker Desktop acik mi?' }
        } else {
            Write-Warning 'Docker bulunamadi. PostgreSQL sunucusu calismiyorsa uygulama veritabanina baglanamaz (README: Gereksinimler).'
        }
    }
    # 'clean' on purpose: IDEs (e.g. the VS Code Java extension, which bundles a newer JDK) can write their own
    # class files into target/classes; Maven would then treat them as up to date and package classes that JDK 21
    # cannot load (UnsupportedClassVersionError), leaving the app running without a window.
    & $maven -B -ntp $repo clean install -DskipTests
    if ($LASTEXITCODE -ne 0) { throw 'Backend paketi olusturulamadi.' }
    $desktopArgs = @('-B', '-ntp', '-f', 'desktop/pom.xml', $repo, 'clean', 'javafx:run')
    if ($Database) {
        # Workspace name = PostgreSQL schema (lowercase letters, digits, _), e.g. 'ekip_demo'.
        $env:REGULON_DATABASE = $Database
    }
    & $maven @desktopArgs
    if ($LASTEXITCODE -ne 0) { throw 'Masaustu uygulamasi baslatilamadi.' }
} finally { $env:REGULON_DATABASE = $previousDatabase; Pop-Location }
