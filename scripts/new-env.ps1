# Creates .env with random local passwords. Refuses to overwrite an existing file.
$root = Split-Path $PSScriptRoot -Parent
$target = Join-Path $root '.env'
if (Test-Path $target) { Write-Error '.env already exists.'; exit 1 }

$rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
$lines = foreach ($line in Get-Content (Join-Path $root '.env.example')) {
    if ($line -match '^([A-Z_]+)=$') {
        $bytes = New-Object byte[] 24
        $rng.GetBytes($bytes)
        '{0}={1}' -f $Matches[1], ([BitConverter]::ToString($bytes) -replace '-', '').ToLower()
    }
}
[IO.File]::WriteAllLines($target, [string[]]$lines)
Write-Output "Created .env with $($lines.Count) random passwords."
