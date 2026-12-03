# Runs official KUMA Cases (hosted generation and Judge; uses KUMA credit), one Case per container run.
# Usage: .\kuma\evaluate.ps1 [-MaxSteps 3] [-Runs 1]
# The key is read once without echo, passed to Docker by name only, and removed afterwards.
param([ValidateRange(1, 10)][int]$MaxSteps = 3, [ValidateRange(1, 10)][int]$Runs = 1)
$ErrorActionPreference = 'Continue'
$kuma = $PSScriptRoot
if (-not $env:KUMA_API_KEY) {
    $secure = Read-Host 'KUMA API key' -AsSecureString
    $env:KUMA_API_KEY = [System.Net.NetworkCredential]::new('', $secure).Password
}
$env:KUMA_MAX_STEPS = "$MaxSteps"
try {
    for ($i = 1; $i -le $Runs; $i++) {
        $log = Join-Path $kuma ("results\evaluate-" + (Get-Date -Format 'yyyyMMdd-HHmmss') + ".log")
        Write-Host "=== Case $i of $Runs (log: $log)"
        docker run --rm -e KUMA_API_KEY -e KUMA_MAX_STEPS `
            --mount "type=bind,source=$kuma\results,target=/results" `
            askdb-eval:course 2>&1 | Tee-Object -FilePath $log |
            Select-String -Pattern '^(Group|Report|Run state|Status|Issues|Evidence gaps|Trace spans|Capture note)|Traceback|Error:'
    }
} finally {
    Remove-Item Env:KUMA_API_KEY -ErrorAction SilentlyContinue
    Remove-Item Env:KUMA_MAX_STEPS -ErrorAction SilentlyContinue
}
