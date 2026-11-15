param([string]$Database)
$ErrorActionPreference = 'Stop'
$projectRoot = $PSScriptRoot
$portableJdk = Join-Path $projectRoot '.tools/java21/jdk-21.0.13+9'
if (Test-Path -LiteralPath $portableJdk) { $env:JAVA_HOME = $portableJdk }
if (-not $env:JAVA_HOME) { throw 'JDK 21 kurun ve JAVA_HOME tanimlayin.' }
$maven = (Get-Command mvn.cmd -ErrorAction Stop).Source
$repo = '-Dmaven.repo.local=' + (Join-Path $projectRoot '.m2/repository')
$previousDatabase = $env:REGULON_DATABASE
Push-Location $projectRoot
try {
    & $maven -B -ntp $repo install -DskipTests
    if ($LASTEXITCODE -ne 0) { throw 'Backend paketi olusturulamadi.' }
    $desktopArgs = @('-B', '-ntp', '-f', 'desktop/pom.xml', $repo, 'javafx:run')
    if ($Database) {
        $absoluteDatabase = [System.IO.Path]::GetFullPath($Database)
        $env:REGULON_DATABASE = $absoluteDatabase
    }
    & $maven @desktopArgs
    if ($LASTEXITCODE -ne 0) { throw 'Masaustu uygulamasi baslatilamadi.' }
} finally { $env:REGULON_DATABASE = $previousDatabase; Pop-Location }
