# Runs one local behavioural suite through preflight.py (no KUMA key, no hosted Case or Judge).
# Usage: .\kuma\preflight.ps1 suites\bt-core.json
# The suite file is a JSON object with an "inputs" array of 1-10 questions sent in one AskDB session.
param([Parameter(Mandatory = $true)][string]$Suite)
$ErrorActionPreference = 'Continue'
$kuma = $PSScriptRoot
$path = if (Test-Path $Suite) { $Suite } else { Join-Path $kuma $Suite }
$spec = Get-Content $path -Raw -Encoding UTF8 | ConvertFrom-Json
$env:PREFLIGHT_INPUTS = ConvertTo-Json -InputObject @($spec.inputs) -Compress
Remove-Item Env:PREFLIGHT_MOCK_MODEL -ErrorAction SilentlyContinue
Remove-Item Env:PREFLIGHT_EXPECTED -ErrorAction SilentlyContinue
$log = Join-Path $kuma ("results\preflight-" + [IO.Path]::GetFileNameWithoutExtension($path) + "-" +
    (Get-Date -Format 'yyyyMMdd-HHmmss') + ".log")
docker run --rm -e PREFLIGHT_INPUTS `
    --mount "type=bind,source=$kuma\results,target=/results" `
    askdb-eval:course python preflight.py 2>&1 | Tee-Object -FilePath $log
Write-Host "Log saved to $log"
