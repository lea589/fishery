param([ValidateSet('up','stop','status')][string]$Action='up')
$ErrorActionPreference='Stop'
$folder = Join-Path $HOME '.fishery'
$settings = Join-Path $folder 'm09.properties'
function New-FisherySecret {
    $bytes = New-Object byte[] 24
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    return [BitConverter]::ToString($bytes).Replace('-','')
}
if (!(Test-Path -LiteralPath $settings)) {
    if ($Action -ne 'up') { throw 'Run start-m09.ps1 up first.' }
    New-Item -ItemType Directory -Force -Path $folder | Out-Null
    $content = "M09_USER=fishery`nM09_SECRET=$(New-FisherySecret)`nM09_REDIS=$(New-FisherySecret)"
    $stream = [IO.File]::Open($settings, [IO.FileMode]::CreateNew, [IO.FileAccess]::Write)
    try {
        $bytes = [Text.Encoding]::ASCII.GetBytes($content)
        $stream.Write($bytes,0,$bytes.Length)
    } finally { $stream.Dispose() }
}
$options = @('compose','--env-file',$settings,'-f',(Join-Path $PSScriptRoot 'compose.m09.yml'))
switch ($Action) {
    'up' { docker @options up -d --wait --wait-timeout 180 }
    'stop' { docker @options stop }
    'status' { docker @options ps }
}
if ($LASTEXITCODE -ne 0) { throw 'Check Docker Desktop, image availability and local ports.' }
