# Builds and tests the ModelTrial backend.
#
# Usage:
#   ./scripts/api-build.ps1            # compile + unit tests
#   ./scripts/api-build.ps1 -SkipTests # compile only
#   ./scripts/api-build.ps1 -Package   # produce the runnable jar
#   ./scripts/api-build.ps1 -Integration  # include Testcontainers tests (needs Docker)

param(
    [switch]$SkipTests,
    [switch]$Package,
    [switch]$Integration
)

$ErrorActionPreference = 'Stop'

# Prefer a JDK 21 toolchain if one is installed; fall back to whatever `java` resolves to.
$candidates = @(
    'C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot',
    'C:\Program Files\Eclipse Adoptium\jdk-21*',
    'C:\Program Files\Microsoft\jdk-21*'
)
foreach ($candidate in $candidates) {
    $resolved = Get-Item $candidate -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($resolved -and (Test-Path (Join-Path $resolved.FullName 'bin\javac.exe'))) {
        $env:JAVA_HOME = $resolved.FullName
        break
    }
}

# Prefer a locally provisioned Maven if present (see README "Local development").
$mavenCandidates = @(
    (Join-Path $env:TEMP 'opencode\maven\apache-maven-3.9.9\bin'),
    (Join-Path $env:USERPROFILE '.m2\wrapper\dists')
)
foreach ($candidate in $mavenCandidates) {
    if (Test-Path (Join-Path $candidate 'mvn.cmd')) {
        $env:PATH = "$candidate;$env:PATH"
        break
    }
}

$apiDir = Join-Path $PSScriptRoot '..\services\api'
Push-Location $apiDir
try {
    # Some developer machines export MAVEN_OPTS=-DskipTests=true globally, which
    # silently disables the suite. Force tests back on explicitly.
    $goals = @('-DskipTests=false', '-Dmaven.test.skip=false')
    if ($SkipTests) {
        $goals = @('-DskipTests=true', '-Dmaven.test.skip=true')
    }
    if ($Package) { $goals += 'package' } else { $goals += 'verify' }
    if ($Integration) { $goals += '-Pintegration' }

    Write-Host ">> mvn $($goals -join ' ')" -ForegroundColor Cyan
    & mvn -B @goals
    if ($LASTEXITCODE -ne 0) {
        throw "Maven failed with exit code $LASTEXITCODE"
    }
}
finally {
    Pop-Location
}
