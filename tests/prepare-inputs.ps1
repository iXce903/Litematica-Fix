param([string]$Destination = (Join-Path $PSScriptRoot '../.local/dependencies'))

$ErrorActionPreference = 'Stop'
$root = (New-Item -ItemType Directory -Force -Path $Destination).FullName
Add-Type -AssemblyName System.IO.Compression.FileSystem

$hashes = @{}
foreach ($line in Get-Content (Join-Path $PSScriptRoot 'upstream-sha256.txt')) {
    $hash, $name = $line -split '\s+', 2
    $hashes[$name] = $hash
}

function Save-PinnedJar([string]$Name, [string]$Url) {
    $path = Join-Path $root $Name
    if (!(Test-Path -LiteralPath $path) -or (Get-FileHash -LiteralPath $path).Hash -ne $hashes[$Name]) {
        curl.exe -fsSL --retry 4 --retry-all-errors -o $path $Url
        if ($LASTEXITCODE -ne 0 -or (Get-FileHash -LiteralPath $path).Hash -ne $hashes[$Name]) {
            throw "Download or checksum failed for $Name"
        }
    }
}

foreach ($game in '26.1.2', '26.2', '26.3', '26.4.1') {
    $target = ConvertFrom-StringData (Get-Content (Join-Path $PSScriptRoot "../versions/$game/gradle.properties") -Raw)
    $litematica = "litematica-fabric-$game-$($target.litematica).jar"
    $malilib = "malilib-fabric-$game-$($target.malilib).jar"
    $servux = "servux-fabric-$game-$($target.servux).jar"
    $modmenu = "modmenu-$($target.modmenu).jar"
    Save-PinnedJar $litematica "https://cdn.modrinth.com/data/bEpr0Arc/versions/$($target.litematicaId)/$litematica"
    Save-PinnedJar $malilib "https://cdn.modrinth.com/data/GcWjdA9I/versions/$($target.malilibId)/$malilib"
    if ($target.servux) { Save-PinnedJar $servux "https://cdn.modrinth.com/data/zQhsx8KF/versions/$($target.servuxId)/$servux" }
    Save-PinnedJar $modmenu "https://cdn.modrinth.com/data/mOgUt4GM/versions/$($target.modmenuId)/$modmenu"

    $networking = "fabric-networking-api-v1-$($target.networking).jar"
    if ($game -eq '26.4.1') {
        Save-PinnedJar $networking "https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-networking-api-v1/$($target.networking)/$networking"
        continue
    }
    $archive = [IO.Compression.ZipFile]::OpenRead((Join-Path $root $malilib))
    try {
        $path = Join-Path $root $networking
        [IO.Compression.ZipFileExtensions]::ExtractToFile($archive.GetEntry("META-INF/jars/$networking"), $path, $true)
        if ((Get-FileHash -LiteralPath $path).Hash -ne $hashes[$networking]) { throw "Checksum mismatch for $networking" }
    } finally {
        $archive.Dispose()
    }
}

$api = 'fabric-api-0.168.0+26.3.jar'
Save-PinnedJar $api "https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/0.168.0+26.3/$api"
