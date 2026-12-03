# Runs official KUMA Cases (hosted generation and Judge; uses KUMA credit), one Case per container run.
# Usage: .\kuma\evaluate.ps1 [-MaxSteps 3] [-Runs 1] [-Completed <n>] [-PauseSeconds 60]
# Stops after -Completed Cases reach report_ready (default: all -Runs attempts), so a busy Judge
# does not use more attempts than needed. The key is read once without echo and removed afterwards.
param([ValidateRange(1, 10)][int]$MaxSteps = 3, [ValidateRange(1, 20)][int]$Runs = 1,
      [int]$Completed = 0, [ValidateRange(0, 600)][int]$PauseSeconds = 60)
$ErrorActionPreference = 'Continue'
$kuma = $PSScriptRoot
if ($Completed -le 0) { $Completed = $Runs }
if (-not $env:KUMA_API_KEY) {
    $secure = Read-Host 'KUMA API key' -AsSecureString
    $env:KUMA_API_KEY = [System.Net.NetworkCredential]::new('', $secure).Password
}
$env:KUMA_MAX_STEPS = "$MaxSteps"
$done = 0
try {
    for ($i = 1; $i -le $Runs -and $done -lt $Completed; $i++) {
        if ($i -gt 1 -and $PauseSeconds -gt 0) { Start-Sleep -Seconds $PauseSeconds }
        $log = Join-Path $kuma ("results\evaluate-" + (Get-Date -Format 'yyyyMMdd-HHmmss') + ".log")
        Write-Host "=== Attempt $i of $Runs, $done of $Completed completed (log: $log)"
        $lines = docker run --rm -e KUMA_API_KEY -e KUMA_MAX_STEPS `
            --mount "type=bind,source=$kuma\results,target=/results" `
            askdb-eval:course 2>&1 | Tee-Object -FilePath $log
        $lines | Select-String -Pattern '^(Group|Report|Run state|Status|Issues|Evidence gaps)|Error: |Support ID' |
            ForEach-Object { Write-Host $_.Line }
        if ($lines | Select-String -SimpleMatch 'Run state: report_ready') { $done++ }
    }
} finally {
    Remove-Item Env:KUMA_API_KEY -ErrorAction SilentlyContinue
    Remove-Item Env:KUMA_MAX_STEPS -ErrorAction SilentlyContinue
}
Write-Host "Completed Cases this session: $done"
