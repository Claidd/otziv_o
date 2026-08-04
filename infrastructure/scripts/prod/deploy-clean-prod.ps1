param(
    [string]$SourceRef = 'origin/main',
    [string]$ReleaseWorktree = '',
    [switch]$SkipFetch,
    [switch]$AllowNonMainSource,
    [switch]$SkipCiVerification,
    [switch]$PrepareOnly,
    [switch]$Help
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

function Show-Help {
    @'
Deploy Otziv from a clean, reviewed Git revision while the development worktree may stay dirty.

The wrapper fetches origin, requires the selected revision to be included in origin/main,
requires all production quality gates to be green, prepares a separate clean worktree,
and then invokes deploy-prod.ps1 from that exact revision.

Example:
  .\infrastructure\scripts\prod\deploy-clean-prod.ps1 `
    -VpsHost 95.213.248.152 -VpsUser hunt -VpsPort 22022 -VpsPath /docker `
    -SshKey "$env:USERPROFILE\.ssh\otziv_vps_ed25519" `
    -EnvFile .env.prod -RemoteEnvFile .env -Tag 5.55

Wrapper options:
  -SourceRef origin/main          Exact commit or ref to deploy. Defaults to origin/main.
  -ReleaseWorktree <path>         Dedicated clean worktree. Defaults to a sibling otziv-release.
  -PrepareOnly                    Prepare and verify the clean worktree without deploying.
  -SkipFetch                      Do not refresh origin before resolving SourceRef.
  -AllowNonMainSource             Emergency: allow a green commit not yet in origin/main.
  -SkipCiVerification             Emergency: bypass GitHub quality-gate verification.

All other arguments are forwarded unchanged to deploy-prod.ps1. The dirty-worktree
override is intentionally rejected by this wrapper.
'@ | Write-Host
}

function Invoke-GitText {
    param(
        [Parameter(Mandatory = $true)][string]$Repository,
        [Parameter(Mandatory = $true)][string[]]$Arguments,
        [Parameter(Mandatory = $true)][string]$FailureMessage
    )

    $output = @(& git -C $Repository @Arguments 2>&1)
    if ($LASTEXITCODE -ne 0) {
        throw $FailureMessage
    }
    return ($output -join [Environment]::NewLine).Trim()
}

function Get-GitHubRepository {
    param([Parameter(Mandatory = $true)][string]$RemoteUrl)

    $patterns = @(
        '^https://github\.com/(?<owner>[A-Za-z0-9_.-]+)/(?<repo>[A-Za-z0-9_.-]+?)(?:\.git)?$',
        '^git@github\.com:(?<owner>[A-Za-z0-9_.-]+)/(?<repo>[A-Za-z0-9_.-]+?)(?:\.git)?$',
        '^ssh://git@github\.com/(?<owner>[A-Za-z0-9_.-]+)/(?<repo>[A-Za-z0-9_.-]+?)(?:\.git)?$'
    )
    foreach ($pattern in $patterns) {
        if ($RemoteUrl -match $pattern) {
            return [pscustomobject]@{
                Owner = $Matches['owner']
                Name = $Matches['repo']
            }
        }
    }
    throw 'origin must be a supported github.com repository URL for CI verification.'
}

function Assert-GitHubQualityGates {
    param(
        [Parameter(Mandatory = $true)][string]$RepositoryRoot,
        [Parameter(Mandatory = $true)][string]$Revision
    )

    $originUrl = Invoke-GitText -Repository $RepositoryRoot -Arguments @('remote', 'get-url', 'origin') `
        -FailureMessage 'Unable to resolve origin for CI verification.'
    $githubRepository = Get-GitHubRepository -RemoteUrl $originUrl
    $headers = @{
        'Accept' = 'application/vnd.github+json'
        'User-Agent' = 'otziv-clean-production-deploy'
        'X-GitHub-Api-Version' = '2022-11-28'
    }
    $githubToken = [Environment]::GetEnvironmentVariable('GITHUB_TOKEN')
    if (-not [string]::IsNullOrWhiteSpace($githubToken)) {
        $headers['Authorization'] = "Bearer $githubToken"
    }

    $apiUri = "https://api.github.com/repos/$($githubRepository.Owner)/$($githubRepository.Name)/commits/$Revision/check-runs?per_page=100&filter=latest"
    try {
        $response = Invoke-RestMethod -Uri $apiUri -Headers $headers -Method Get
    } catch {
        throw "Unable to verify GitHub quality gates for $Revision. Deployment remains blocked."
    }

    $requiredChecks = @(
        'Repository contracts',
        'Backend (full Testcontainers suite)',
        'Frontend (unit and production build)',
        'Mobile web (unit and production build)',
        'WhatsApp gateway (unit)',
        'External review worker (syntax and health)',
        'SQL injection guard',
        'gitleaks'
    )
    $problems = [Collections.Generic.List[string]]::new()
    foreach ($requiredCheck in $requiredChecks) {
        $matchingRuns = @($response.check_runs | Where-Object { $_.name -ceq $requiredCheck })
        if ($matchingRuns.Count -ne 1) {
            $problems.Add("$requiredCheck (missing or ambiguous)")
            continue
        }
        $run = $matchingRuns[0]
        if ($run.status -cne 'completed' -or $run.conclusion -cne 'success') {
            $problems.Add("$requiredCheck ($($run.status)/$($run.conclusion))")
        }
    }
    if ($problems.Count -gt 0) {
        throw "Required GitHub quality gates are not green for ${Revision}:`n$($problems -join [Environment]::NewLine)"
    }
    Write-Host "GitHub quality gates: all $($requiredChecks.Count) required checks passed."
}

function Get-FullPath {
    param([Parameter(Mandatory = $true)][string]$Path)
    return [IO.Path]::GetFullPath($Path).TrimEnd([IO.Path]::DirectorySeparatorChar, [IO.Path]::AltDirectorySeparatorChar)
}

if ($Help) {
    Show-Help
    exit 0
}

$deployArguments = @($args)
if (@($deployArguments | Where-Object { $_ -is [string] -and $_ -match '^-{1,2}AllowD' }).Count -gt 0) {
    throw 'deploy-clean-prod.ps1 never forwards AllowDirtyWorktree. Use deploy-prod.ps1 directly only for an audited emergency.'
}
if ($SourceRef -notmatch '^[A-Za-z0-9][A-Za-z0-9._/@:+~^-]{0,200}$') {
    throw 'SourceRef contains unsupported characters or is too long.'
}

$scriptRoot = Split-Path -Parent $MyInvocation.MyCommand.Path
$repoRoot = Get-FullPath (Resolve-Path (Join-Path $scriptRoot '..\..\..')).Path
if ([string]::IsNullOrWhiteSpace($ReleaseWorktree)) {
    $ReleaseWorktree = Join-Path (Split-Path -Parent $repoRoot) 'otziv-release'
}
$releaseRoot = Get-FullPath $ReleaseWorktree
$repoPrefix = $repoRoot + [IO.Path]::DirectorySeparatorChar
if ($releaseRoot.Equals($repoRoot, [StringComparison]::OrdinalIgnoreCase) -or
    $releaseRoot.StartsWith($repoPrefix, [StringComparison]::OrdinalIgnoreCase)) {
    throw 'ReleaseWorktree must be a dedicated directory outside the development worktree.'
}

if (-not $SkipFetch) {
    & git -C $repoRoot fetch --prune origin
    if ($LASTEXITCODE -ne 0) {
        throw 'Unable to refresh origin. Deployment remains blocked.'
    }
}

$revision = Invoke-GitText -Repository $repoRoot `
    -Arguments @('rev-parse', '--verify', '--end-of-options', "${SourceRef}^{commit}") `
    -FailureMessage "Unable to resolve SourceRef: $SourceRef"
if ($revision -notmatch '^[0-9a-f]{40}$') {
    throw 'SourceRef did not resolve to one exact Git commit.'
}

$defaultRemoteRef = Invoke-GitText -Repository $repoRoot `
    -Arguments @('symbolic-ref', '--quiet', '--short', 'refs/remotes/origin/HEAD') `
    -FailureMessage 'origin/HEAD is not configured; production source cannot be verified.'
if (-not $AllowNonMainSource) {
    & git -C $repoRoot merge-base --is-ancestor $revision $defaultRemoteRef
    if ($LASTEXITCODE -ne 0) {
        throw "$revision is not included in $defaultRemoteRef. Merge and push it before production deployment."
    }
} else {
    Write-Warning "Allowing a source outside $defaultRemoteRef by explicit override."
}

if (-not $SkipCiVerification) {
    Assert-GitHubQualityGates -RepositoryRoot $repoRoot -Revision $revision
} else {
    Write-Warning 'GitHub quality-gate verification was bypassed explicitly.'
}

if (Test-Path -LiteralPath $releaseRoot) {
    if (-not (Test-Path -LiteralPath $releaseRoot -PathType Container)) {
        throw "ReleaseWorktree exists but is not a directory: $releaseRoot"
    }
    $targetTop = Get-FullPath (Invoke-GitText -Repository $releaseRoot -Arguments @('rev-parse', '--show-toplevel') `
        -FailureMessage 'Existing ReleaseWorktree is not a Git worktree.')
    if (-not $targetTop.Equals($releaseRoot, [StringComparison]::OrdinalIgnoreCase)) {
        throw 'Existing ReleaseWorktree resolves to an unexpected Git top-level directory.'
    }
    $sourceCommonDir = Get-FullPath (Invoke-GitText -Repository $repoRoot `
        -Arguments @('rev-parse', '--path-format=absolute', '--git-common-dir') `
        -FailureMessage 'Unable to resolve source Git common directory.')
    $targetCommonDir = Get-FullPath (Invoke-GitText -Repository $releaseRoot `
        -Arguments @('rev-parse', '--path-format=absolute', '--git-common-dir') `
        -FailureMessage 'Unable to resolve release Git common directory.')
    if (-not $sourceCommonDir.Equals($targetCommonDir, [StringComparison]::OrdinalIgnoreCase)) {
        throw 'Existing ReleaseWorktree belongs to a different Git repository.'
    }
    $releaseChanges = Invoke-GitText -Repository $releaseRoot `
        -Arguments @('status', '--porcelain', '--untracked-files=all') `
        -FailureMessage 'Unable to verify the release worktree state.'
    if (-not [string]::IsNullOrWhiteSpace($releaseChanges)) {
        throw "ReleaseWorktree contains changes and will not be switched automatically:`n$releaseChanges"
    }
    & git -C $releaseRoot switch --detach $revision
    if ($LASTEXITCODE -ne 0) {
        throw 'Unable to switch the clean release worktree to the selected revision.'
    }
} else {
    $releaseParent = Split-Path -Parent $releaseRoot
    if ([string]::IsNullOrWhiteSpace($releaseParent)) {
        throw 'ReleaseWorktree must have a dedicated parent directory.'
    }
    New-Item -ItemType Directory -Path $releaseParent -Force | Out-Null
    & git -C $repoRoot worktree add --detach $releaseRoot $revision
    if ($LASTEXITCODE -ne 0) {
        throw 'Unable to create the clean release worktree.'
    }
}

$releaseRevision = Invoke-GitText -Repository $releaseRoot -Arguments @('rev-parse', '--verify', 'HEAD') `
    -FailureMessage 'Unable to verify the prepared release revision.'
$releaseChanges = Invoke-GitText -Repository $releaseRoot -Arguments @('status', '--porcelain', '--untracked-files=all') `
    -FailureMessage 'Unable to verify the prepared release state.'
if ($releaseRevision -cne $revision -or -not [string]::IsNullOrWhiteSpace($releaseChanges)) {
    throw 'Prepared release worktree is not the exact clean revision selected for deployment.'
}

Write-Host "Clean release worktree: $releaseRoot"
Write-Host "Selected revision: $revision ($SourceRef)"
if ($PrepareOnly) {
    Write-Host 'Preparation completed; production deployment was not started.'
    exit 0
}

$deployPath = Join-Path $releaseRoot 'infrastructure\scripts\prod\deploy-prod.ps1'
if (-not (Test-Path -LiteralPath $deployPath -PathType Leaf)) {
    throw "Selected revision does not contain deploy-prod.ps1: $revision"
}
& $deployPath @deployArguments
if ($LASTEXITCODE -ne 0) {
    throw "Clean production deployment failed with exit code $LASTEXITCODE."
}
