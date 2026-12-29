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
        $started = $false
        if (Get-Command docker -ErrorAction SilentlyContinue) {
            # Docker reports progress on stderr; with 'Stop', PowerShell 5.1 aborts on it when stderr is redirected.
            $ErrorActionPreference = 'Continue'
            & docker compose up -d --wait
            $started = $LASTEXITCODE -eq 0
            $ErrorActionPreference = 'Stop'
        }
        # Not fatal: the server saved on the sign-in screen (Server...) may be another computer.
        if (-not $started) {
            Write-Warning 'Bu bilgisayardaki PostgreSQL baslatilamadi (Docker Desktop kurulu ve acik mi?). Uygulama yine de acilacak.'
            Write-Warning 'Baska bir bilgisayardaki sunucuyu kullaniyorsaniz sorun yok: giris ekraninda Server... ile secilir (README).'
        }
    }
    # Own build folder on purpose: an open IDE (e.g. the VS Code Java extension, which bundles a newer JDK) deletes and
    # rewrites target/classes while Maven compiles. That breaks the build or packages classes JDK 21 cannot load.
    $output = '-Dbuild.output=target/start'
    & $maven -B -ntp $repo $output clean install -DskipTests
    if ($LASTEXITCODE -ne 0) { throw 'Backend paketi olusturulamadi.' }
    $desktopArgs = @('-B', '-ntp', '-f', 'desktop/pom.xml', $repo, $output, 'clean', 'javafx:run')
    if ($Database) {
        # Workspace name = PostgreSQL schema (lowercase letters, digits, _), e.g. 'ekip_demo'.
        $env:REGULON_DATABASE = $Database
    }
    & $maven @desktopArgs
    if ($LASTEXITCODE -ne 0) { throw 'Masaustu uygulamasi baslatilamadi.' }
} finally { $env:REGULON_DATABASE = $previousDatabase; Pop-Location }
