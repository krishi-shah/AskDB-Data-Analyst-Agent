# Builds the AskDB JAR, stages it with the dataset next to the Dockerfile, and builds the image.
# Run from the repository root or from kuma/:  .\kuma\build.ps1
# Docker and Maven write progress to stderr; failures are detected by exit code instead.
$ErrorActionPreference = 'Continue'
$kuma = $PSScriptRoot
$root = Split-Path $kuma -Parent

Push-Location $root
try {
    & .\mvnw.cmd -q package -DskipTests
    if ($LASTEXITCODE -ne 0) { throw "Maven build failed" }
} finally {
    Pop-Location
}
Copy-Item "$root\target\askdb.jar" "$kuma\my-agent.jar" -Force
Copy-Item "$root\data\sample_store.db" "$kuma\sample_store.db" -Force
New-Item -ItemType Directory -Path "$kuma\results" -Force | Out-Null
docker build -t askdb-eval:course $kuma
if ($LASTEXITCODE -ne 0) { throw "docker build failed" }
