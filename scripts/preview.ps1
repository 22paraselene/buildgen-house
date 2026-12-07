[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
if (-not $env:JAVA_HOME) {
    $env:JAVA_HOME = 'C:\Program Files\Java\jdk-21'
}
$mod = Join-Path $root 'mod'
$seed0 = Join-Path $mod 'build\preview\seed-0'
$seed3 = Join-Path $mod 'build\preview\seed-3'
$seed12 = Join-Path $mod 'build\preview\seed-12'
$seedOverlap = Join-Path $mod 'build\preview\seed--8678329067310088068'
$seedDirs = @($seed0, $seed3, $seed12, $seedOverlap)

foreach ($dir in $seedDirs) {
    if (Test-Path $dir) {
        Remove-Item -LiteralPath $dir -Recurse -Force
    }
}

function Test-PreviewOutputs {
    foreach ($dir in $seedDirs) {
        if (-not (Test-Path $dir)) { return $false }
        if (@(Get-ChildItem -Path $dir -Filter '*.png' -File).Count -eq 0) { return $false }
    }
    return $true
}

Push-Location $mod
try {
    & .\gradlew.bat test --offline --tests "com.buildgen.preview.PlanPreviewTest"
    $code = $LASTEXITCODE
    if ($code -eq 0 -and -not (Test-PreviewOutputs)) {
        & .\gradlew.bat test --offline --rerun-tasks --tests "com.buildgen.preview.PlanPreviewTest"
        $code = $LASTEXITCODE
    }
}
finally {
    Pop-Location
}

if ($code -ne 0) {
    Write-Error "PlanPreviewTest failed with exit code $code"
    exit $code
}

$pngs = @()
foreach ($dir in $seedDirs) {
    if (-not (Test-Path $dir)) {
        Write-Error "preview directory missing: $dir"
        exit 1
    }
    $found = @(Get-ChildItem -Path $dir -Filter '*.png' -File)
    if ($found.Count -eq 0) {
        Write-Error "no PNG files in $dir"
        exit 1
    }
    $pngs += $found
}

Write-Host "preview seed-0 : $seed0"
Write-Host "preview seed-3 : $seed3"
Write-Host "preview seed-12: $seed12"
Write-Host "preview seed-$(-8678329067310088068): $seedOverlap"
Write-Host ("PNG count: {0} ({1} expected: {2} seeds x 9)" -f $pngs.Count,
    ($seedDirs.Count * 9), $seedDirs.Count)
exit 0
