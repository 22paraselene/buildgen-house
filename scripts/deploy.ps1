[CmdletBinding()]
param(
    [switch]$NoBuild,
    [switch]$RunTests,
    [switch]$Online,
    [string]$ModsDir = '',
    [string]$JavaHome = 'C:\Program Files\Java\jdk-21',
    [string]$ProxyHost = '127.0.0.1',
    [string]$ProxyPort = '7897'
)

$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
$mod = Join-Path $root 'mod'
$gradlew = Join-Path $mod 'gradlew.bat'
if (-not (Test-Path -LiteralPath $gradlew)) {
    throw "gradlew.bat not found: $gradlew"
}

$mods = if ($ModsDir) { $ModsDir } else { Join-Path $root 'mods' }
if (-not (Test-Path -LiteralPath $mods)) {
    New-Item -ItemType Directory -Path $mods -Force | Out-Null
}
$target = Join-Path $mods 'buildgen-1.0.0.jar'
$built = Join-Path $mod 'build\libs\buildgen-1.0.0.jar'

if (-not $NoBuild) {
    if (-not $env:JAVA_HOME) {
        if (-not (Test-Path -LiteralPath $JavaHome)) {
            throw "JAVA_HOME is empty and JDK was not found at: $JavaHome"
        }
        $env:JAVA_HOME = $JavaHome
    }

    $gradleArgs = @()
    if ($Online) {
        if ($ProxyHost) { $gradleArgs += "-Dhttps.proxyHost=$ProxyHost" }
        if ($ProxyPort) { $gradleArgs += "-Dhttps.proxyPort=$ProxyPort" }
    } else {
        $gradleArgs += '--offline'
    }
    if ($RunTests) {
        $gradleArgs += 'build'
    } else {
        $gradleArgs += @('build', '-x', 'test')
    }

    Write-Host "[deploy] Building: gradlew.bat $($gradleArgs -join ' ')"
    Push-Location $mod
    try {
        & .\gradlew.bat @gradleArgs
        $code = $LASTEXITCODE
    } finally {
        Pop-Location
    }
    if ($code -ne 0) {
        throw "Gradle build failed with exit code $code"
    }
}

if (-not (Test-Path -LiteralPath $built)) {
    throw "Built jar not found: $built"
}

$generatorVersion = 'unknown'
$generator = Join-Path $mod 'src\main\java\com\buildgen\plan\HouseGenerator.java'
if (Test-Path -LiteralPath $generator) {
    $match = Select-String -Path $generator -Pattern 'GENERATOR_VERSION\s*=\s*(\d+)' |
        Select-Object -First 1
    if ($match) { $generatorVersion = $match.Matches[0].Groups[1].Value }
}

if (Test-Path -LiteralPath $target) {
    $stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
    $backup = "$target.bak-$stamp"
    $counter = 1
    while (Test-Path -LiteralPath $backup) {
        $backup = "$target.bak-$stamp-$counter"
        $counter++
    }
    Copy-Item -LiteralPath $target -Destination $backup -Force
    Write-Host "[deploy] Backup: $backup"
}

try {
    Copy-Item -LiteralPath $built -Destination $target -Force
} catch {
    throw "Could not replace $target. Close Minecraft first, then retry. $($_.Exception.Message)"
}

$item = Get-Item -LiteralPath $target
$hash = (Get-FileHash -LiteralPath $target -Algorithm SHA256).Hash
Write-Host "[deploy] Deployed: $target"
Write-Host "[deploy] Size: $($item.Length) bytes"
Write-Host "[deploy] SHA256: $hash"
Write-Host "[deploy] Generator version: $generatorVersion"
Write-Host '[deploy] Restart Minecraft and generate a new building.'
exit 0
