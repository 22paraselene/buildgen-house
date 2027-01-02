[CmdletBinding()]
param(
    [string]$Building,
    [switch]$Studio,
    [switch]$AtWindow,
    [switch]$Chimney,
    [ValidatePattern('^[a-z0-9_-]+$')][string]$Window,
    [ValidatePattern('^[a-z0-9_-]+$')][string]$Furniture,
    [long]$Seed = 0,
    [string]$Style,
    [Nullable[int]]$SliceY,
    [string]$Owner,
    [ValidatePattern('^[a-z0-9_-]+$')][string]$Room,
    [ValidateRange(1,2147483647)][int]$Width = 9,
    [ValidateRange(1,2147483647)][int]$Depth = 9,
    [ValidateSet(1,2)][int]$Storey = 1,
    [ValidateSet(0,180)][int]$Turn = 0,
    [string]$OutputRoot
)

$ErrorActionPreference = 'Stop'
if (-not $OutputRoot) {
    $OutputRoot = [System.IO.Path]::GetFullPath((Join-Path (Split-Path -Parent $PSScriptRoot) 'mod\build\preview'))
}
if ($AtWindow -and (-not $Window -or -not $Furniture)) { throw 'AtWindow requires -Window and -Furniture.' }
if ($Studio) {
    if ($Room -or $PSBoundParameters.ContainsKey('Storey')) { throw 'Studio uses its own single room.' }
    if (-not $Building) { $Building = 'small_house' }
} elseif ($Chimney -or $Window -or $Furniture) {
    throw 'Chimney, Window and Furniture require -Studio.'
}
$buildingOnlyParams = @('Seed','Style','SliceY','Owner','Room','Width','Depth','Storey','Turn')
if (-not $Building -and ($buildingOnlyParams | Where-Object { $PSBoundParameters.ContainsKey($_) })) {
    throw 'Supply -Building when requesting a seed, style or slice.'
}
if (-not $Studio -and -not $Room -and ($PSBoundParameters.ContainsKey('Width') -or $PSBoundParameters.ContainsKey('Depth') -or $PSBoundParameters.ContainsKey('Storey'))) {
    throw 'Width, Depth and Storey require -Room.'
}
$previous = @{}
Push-Location (Join-Path $PSScriptRoot '..\mod')
try {
    foreach ($key in 'JAVA_HOME','BUILDGEN_PREVIEW_ID','BUILDGEN_PREVIEW_STYLE','BUILDGEN_PREVIEW_SEED','BUILDGEN_PREVIEW_Y',
            'BUILDGEN_PREVIEW_STUDIO','BUILDGEN_PREVIEW_AT_WINDOW','BUILDGEN_PREVIEW_CHIMNEY','BUILDGEN_PREVIEW_WINDOW','BUILDGEN_PREVIEW_FURNITURE',
            'BUILDGEN_PREVIEW_ROOM','BUILDGEN_PREVIEW_OWNER','BUILDGEN_PREVIEW_WIDTH','BUILDGEN_PREVIEW_DEPTH','BUILDGEN_PREVIEW_STOREY','BUILDGEN_PREVIEW_TURN',
            'BUILDGEN_PREVIEW_ROOT') {
        $previous[$key] = [Environment]::GetEnvironmentVariable($key)
    }
    if (-not $env:JAVA_HOME -and (Test-Path -LiteralPath 'C:\Program Files\Java\jdk-21')) { $env:JAVA_HOME = 'C:\Program Files\Java\jdk-21' }
    $env:BUILDGEN_PREVIEW_ROOT = [System.IO.Path]::GetFullPath($OutputRoot)
    if ($Building) {
        $env:BUILDGEN_PREVIEW_ID = $Building
        $env:BUILDGEN_PREVIEW_AT_WINDOW = $AtWindow.IsPresent.ToString()
        $env:BUILDGEN_PREVIEW_STUDIO = $Studio.IsPresent.ToString()
        $env:BUILDGEN_PREVIEW_CHIMNEY = $Chimney.IsPresent.ToString()
        $env:BUILDGEN_PREVIEW_WINDOW = $Window
        $env:BUILDGEN_PREVIEW_FURNITURE = $Furniture
        $env:BUILDGEN_PREVIEW_ROOM = $Room
        $env:BUILDGEN_PREVIEW_OWNER = $Owner
        $env:BUILDGEN_PREVIEW_WIDTH = "$Width"
        $env:BUILDGEN_PREVIEW_DEPTH = "$Depth"
        $env:BUILDGEN_PREVIEW_STOREY = "$Storey"
        $env:BUILDGEN_PREVIEW_TURN = "$Turn"
        $env:BUILDGEN_PREVIEW_SEED = "$Seed"
        $env:BUILDGEN_PREVIEW_STYLE = $Style
        $env:BUILDGEN_PREVIEW_Y = "$SliceY"
        $suite = 'com.buildgen.preview.BuildingPreviewTest.previewBuilding'
    } else {
        $suite = 'com.buildgen.preview.PlanPreviewTest'
    }
    $started = [DateTime]::UtcNow
    & .\gradlew.bat test --offline --rerun --tests $suite
    if ($LASTEXITCODE -ne 0) {
        $report = 'build\test-results\test\TEST-com.buildgen.preview.BuildingPreviewTest.xml'
        if ($Building -and (Test-Path -LiteralPath $report) -and (Get-Item -LiteralPath $report).LastWriteTimeUtc -ge $started) {
            $result = [xml](Get-Content -LiteralPath $report -Raw -Encoding UTF8)
            $failure = $result.SelectSingleNode('//failure')
            if ($failure) {
                # JVM class initialization can hide the configuration error under a wrapper.
                $causes = @($failure.InnerText -split '\r?\n' | Where-Object { $_ -match '^Caused by:' })
                $message = $failure.GetAttribute('message')
                if ($causes.Count) { $message += [Environment]::NewLine + ($causes -join [Environment]::NewLine) }
                throw $message
            }
        }
        throw "Preview failed ($LASTEXITCODE)"
    }
    if ($Building) {
        $resultDir = Get-Content -LiteralPath (Join-Path $env:BUILDGEN_PREVIEW_ROOT '.last-output.txt') -Encoding UTF8
        if ($Studio) {
            Get-Content -LiteralPath (Join-Path $resultDir 'plan.txt') -Encoding UTF8 | Select-String '^notes=\[.+\]' |
                ForEach-Object { Write-Warning $_.Line }
        }
        Write-Output $resultDir
    } else {
        Write-Output $env:BUILDGEN_PREVIEW_ROOT
    }
}
finally {
    foreach ($key in $previous.Keys) { [Environment]::SetEnvironmentVariable($key, $previous[$key]) }
    Pop-Location
}
