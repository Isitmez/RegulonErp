param([string]$BootstrapUser)
$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try {
    $repo = '-Dmaven.repo.local=' + (Join-Path $PSScriptRoot '.m2/repository')
    # Own build folder, like start-desktop.ps1: an open IDE rewrites target/classes.
    & mvn.cmd -B -ntp $repo '-Dbuild.output=target/server' clean package -DskipTests org.apache.maven.plugins:maven-dependency-plugin:3.8.1:copy-dependencies '-DincludeScope=runtime' '-DoutputDirectory=target/server/server-libs'
    if ($LASTEXITCODE -ne 0) { throw 'Server build failed.' }
    $serverArgs = @()
    if ($BootstrapUser) { $serverArgs = @('bootstrap', $BootstrapUser) }
    & java.exe -cp 'target/server/classes;target/server/server-libs/*' com.regulon.central.CentralServer @serverArgs
    if ($LASTEXITCODE -ne 0) { throw 'Server command failed.' }
} finally { Pop-Location }
