param(
    [string]$CredentialFile = "data/monitoring/mysqld-exporter.cnf",
    [ValidateRange(1, 2147483647)][int]$ExpectedGid = 65532
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

if (-not $IsLinux) {
    throw "Exporter credential ownership must be verified on the Linux target host."
}

$sourceItem = Get-Item -LiteralPath $CredentialFile -Force -ErrorAction Stop
if ($sourceItem.PSIsContainer) {
    throw "MySQL exporter credential path is not a regular file."
}
if ($null -ne $sourceItem.LinkType -or ($sourceItem.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
    throw "MySQL exporter credential file must not be a symlink or reparse point."
}
if ($sourceItem.Length -lt 48 -or $sourceItem.Length -gt 4096) {
    throw "MySQL exporter credential file has an unexpected bounded size."
}

$resolved = $sourceItem.FullName
$stat = @(& stat --format '%a %u %g' -- $resolved)
if ($LASTEXITCODE -ne 0 -or $stat.Count -ne 1) {
    throw "Unable to verify MySQL exporter credential ownership."
}
$parts = $stat[0].Trim() -split '\s+'
if ($parts.Count -ne 3 -or $parts[0] -ne '440' -or $parts[1] -ne '0' -or $parts[2] -ne "$ExpectedGid") {
    throw "MySQL exporter credential must be root:$ExpectedGid with mode 0440."
}

# Read only after ownership/mode checks. Never include content in output/errors.
$content = Get-Content -LiteralPath $resolved -Raw -ErrorAction Stop
if ($content -match '(?i)REPLACE_WITH|CHANGE_ME|example|placeholder') {
    throw "MySQL exporter credential still contains a placeholder."
}
if ($content -notmatch '(?m)^\[client\]\s*$' -or
    $content -notmatch '(?m)^user\s*=\s*otziv_exporter\s*$' -or
    $content -notmatch '(?m)^password\s*=\s*[^\s]{24,256}\s*$' -or
    $content -notmatch '(?m)^protocol\s*=\s*tcp\s*$') {
    throw "MySQL exporter credential is missing the reviewed client fields."
}
if ([regex]::Matches($content, '(?m)^\s*\[[^]]+\]\s*$').Count -ne 1) {
    throw "MySQL exporter credential must contain only the [client] section."
}

Write-Host "Infra metrics preflight passed (credential content redacted)."
