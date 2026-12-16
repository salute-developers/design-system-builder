# Run with pwsh -NoProfile -File local-dev/test_setup_preflight.ps1
# Exercise real PowerShell file handling without starting or stopping any containers.
$ErrorActionPreference = 'Stop'
$fixture = Join-Path ([IO.Path]::GetTempPath()) ([guid]::NewGuid().ToString())
$setup = Join-Path $fixture 'setup-local.ps1'
function docker {
    $global:LASTEXITCODE = 0
    if (($args -join ' ') -eq 'compose version') { return }
    if (($args -join ' ') -like '* config --format json') {
        if ($observed.configFailure) { throw 'Compose unavailable' }
        return '{"services":{"backend":{"environment":{"DS_COMPOSE_SEED_CORE_CHANNEL":"stable","DS_WEB_SEED_CORE_CHANNEL":"dev"}}}}'
    }
    $observed.unexpected = $args -join ' '
    throw "Unexpected Docker call: $args"
}
$observed = @{}
function Invoke-WebRequest {
    param($Uri, $OutFile, [switch]$UseBasicParsing, $TimeoutSec)
    $observed.download = $OutFile
    throw 'Simulated download failure'
}
function Assert-SetupFails([hashtable]$options, [string]$expected) {
    try { & $setup @options }
    catch {
        if ($observed.unexpected) { throw $observed.unexpected }
        if ($_.Exception.Message -notmatch $expected) { throw }
        return
    }
    throw "Expected setup failure matching $expected"
}
try {
    New-Item -ItemType Directory -Path $fixture | Out-Null
    Copy-Item (Join-Path $PSScriptRoot '../setup-local.ps1') $setup
    $env:DSBUILDER_WEB_API_META = $null
    $env:DSBUILDER_WEB_CORE_LIBRARY = $null
    $missing = Join-Path $fixture 'missing.zip'
    Assert-SetupFails @{ PluginZip=$missing } 'Compose Core \(stable\).*missing.zip'
    Assert-SetupFails @{ Reset=$true; PluginZip=$setup; WebPluginZip=$missing } 'Web Core \(dev\).*missing.zip'
    Assert-SetupFails @{ Reset=$true; PluginZip=$setup; WebPluginZip='https://example.test/web.zip' } 'Simulated download failure'
    if (Test-Path -LiteralPath $observed.download) { throw 'Temporary Web archive was not removed' }
    $observed.configFailure = $true
    $env:DSBUILDER_WEB_API_META = $missing
    $env:DSBUILDER_WEB_CORE_VERSION = '1'
    Assert-SetupFails @{ Reset=$true; PluginZip=$setup } 'Web Core \(unknown channel\).*Web API metadata file not found'
    $env:DSBUILDER_WEB_API_META = Join-Path $fixture 'locked.json'
    $locked = [IO.File]::Open($env:DSBUILDER_WEB_API_META, 'Create', 'ReadWrite', 'None')
    try {
        Assert-SetupFails @{ Reset=$true; PluginZip=$setup } 'Web Core .*locked.json'
    } finally {
        $locked.Dispose()
    }
    $env:DSBUILDER_WEB_CORE_LIBRARY = 'other'
    Assert-SetupFails @{ Reset=$true; PluginZip=$setup } 'plasma-new-hope'
    Write-Host 'PowerShell preflight passed'
} finally {
    Remove-Item -LiteralPath $fixture -Recurse -Force
}
