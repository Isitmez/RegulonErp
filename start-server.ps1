param([string]$BootstrapUser)
$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try {
    $repo = '-Dmaven.repo.local=' + (Join-Path $PSScriptRoot '.m2/repository')
    & mvn.cmd -B -ntp $repo package -DskipTests org.apache.maven.plugins:maven-dependency-plugin:3.8.1:copy-dependencies '-DincludeScope=runtime' '-DoutputDirectory=target/server-libs'
    if ($LASTEXITCODE -ne 0) { throw 'Server build failed.' }
    $serverArgs = @()
    if ($BootstrapUser) { $serverArgs = @('bootstrap', $BootstrapUser) }
    & java.exe -cp 'target/classes;target/server-libs/*' com.regulon.central.CentralServer @serverArgs
    if ($LASTEXITCODE -ne 0) { throw 'Server command failed.' }
} finally { Pop-Location }
