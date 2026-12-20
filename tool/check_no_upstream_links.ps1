$ErrorActionPreference = "Stop"

$patterns = @(
    "https?://(www\.)?simpmusic\.org",
    "github\.com/maxrave-dev/SimpMusic",
    "api\.github\.com/repos/maxrave-dev",
    "raw\.githubusercontent\.com/maxrave-dev",
    "maxrave\.dev",
    "https?://t\.me/",
    "https?://discord\.gg/",
    "discord\.com/invite",
    "crowdin\.com",
    "weblate",
    "ko-fi\.com",
    "buymeacoffee\.com",
    "patreon\.com",
    "paypal\.me",
    "opencollective\.com",
    "liberapay\.com",
    "f-droid\.org/api",
    "izzyondroid",
    "play\.google\.com/store/apps/details\?id=com\.maxrave",
    "sourceforge\.net/projects/simpmusic",
    "api\.simpmusic\.org",
    "SENTRY_DSN",
    "SENTRY_AUTH_TOKEN",
    "org\.set\(`"simpmusic`"\)"
)
$regex = ($patterns -join "|")
$skipExt = @(".png",".jpg",".jpeg",".webp",".gif",".ico",".jar",".apk",".aab",".so",".bin",".ttf",".otf",".woff",".woff2",".keystore",".jks",".zip",".mp3",".ogg",".wav")

$allowlistPath = Join-Path $PSScriptRoot "upstream_allowlist.txt"
$allowPatterns = Get-Content $allowlistPath | Where-Object { $_ -and -not $_.StartsWith("#") }

function Check-Repo($repoPath, $prefix) {
    $files = if ($repoPath -eq ".") { git ls-files } else { git -C $repoPath ls-files }
    $violations = New-Object System.Collections.Generic.List[string]
    foreach ($f in $files) {
        $ext = [System.IO.Path]::GetExtension($f).ToLowerInvariant()
        if ($skipExt -contains $ext) { continue }
        $full = if ($repoPath -eq ".") { $f } else { Join-Path $repoPath $f }
        if (-not (Test-Path $full -PathType Leaf)) { continue }
        $hits = Select-String -Path $full -Pattern $regex -CaseSensitive:$false
        foreach ($h in $hits) {
            $displayFile = if ($prefix) { "$prefix/$f" } else { $f }
            $entry = "${displayFile}:$($h.LineNumber) | $($h.Line.Trim())"
            $allowed = $false
            foreach ($ap in $allowPatterns) {
                if ($entry -match $ap) { $allowed = $true; break }
            }
            if (-not $allowed) {
                $violations.Add($entry)
            }
        }
    }
    return $violations
}

$allViolations = New-Object System.Collections.Generic.List[string]
foreach ($v in @(Check-Repo "." "")) { if ($v) { $allViolations.Add($v) } }
foreach ($v in @(Check-Repo "core" "core")) { if ($v) { $allViolations.Add($v) } }

if ($allViolations.Count -gt 0) {
    Write-Host "FAIL: Found $($allViolations.Count) disallowed upstream reference(s):" -ForegroundColor Red
    $allViolations | ForEach-Object { Write-Host "  $_" }
    exit 1
}

Write-Host "PASS: Zero disallowed upstream links or update channels found across app and core." -ForegroundColor Green
exit 0
