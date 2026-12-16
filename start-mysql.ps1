$ErrorActionPreference = 'Stop'
Push-Location (Join-Path $PSScriptRoot 'server')
$previousProfile = $env:SPRING_PROFILES_ACTIVE
$entered = $false
try {
    if (Get-NetTCPConnection -LocalPort 18080 -State Listen -ErrorAction SilentlyContinue) {
        throw 'Port 18080 is busy. Stop the previous backend before starting MySQL mode.'
    }
    if (-not $env:FISH_DB_PASSWORD) {
        $secret = Read-Host 'Local MySQL password (hidden)' -AsSecureString
        if ($secret.Length -eq 0) { throw 'Password required.' }
        $entered = $true
        $env:FISH_DB_PASSWORD = [System.Net.NetworkCredential]::new('', $secret).Password
        $secret.Dispose()
    }
    $env:SPRING_PROFILES_ACTIVE = 'dev'
    & mvn -ntp spring-boot:run
    if ($LASTEXITCODE -ne 0) { throw 'Spring Boot did not exit normally.' }
} finally {
    if ($entered) { $env:FISH_DB_PASSWORD = $null }
    $env:SPRING_PROFILES_ACTIVE = $previousProfile
    Pop-Location
}

