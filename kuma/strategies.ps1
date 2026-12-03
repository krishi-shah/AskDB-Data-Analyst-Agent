# Saves the KUMA strategy catalog to kuma\catalog.json and lists the group ids and versions.
# Usage: .\kuma\strategies.ps1   (the key is read without echo and removed afterwards)
$ErrorActionPreference = 'Continue'
$kuma = $PSScriptRoot
if (-not $env:KUMA_API_KEY) {
    $secure = Read-Host 'KUMA API key' -AsSecureString
    $env:KUMA_API_KEY = [System.Net.NetworkCredential]::new('', $secure).Password
}
try {
    & "$kuma\.venv-kuma\Scripts\kuma.exe" strategies list --output "$kuma\catalog.json" | Out-Null
} finally {
    Remove-Item Env:KUMA_API_KEY -ErrorAction SilentlyContinue
}
& "$kuma\.venv-kuma\Scripts\python.exe" -c @"
import json
data = json.load(open(r'$kuma\catalog.json', encoding='utf-8'))
groups = data.get('strategy_groups', data if isinstance(data, list) else data.get('groups', []))
for g in groups:
    print(g.get('id') or g.get('strategy_group_id'), g.get('version') or g.get('strategy_group_version'), '-', g.get('title') or g.get('name', ''))
"@
