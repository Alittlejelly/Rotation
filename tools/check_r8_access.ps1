# Static check: find classes in an APK whose superclass or implemented interface is not public
# while living in a different package. Such pairs crash at runtime with:
#   java.lang.IllegalAccessError: Class X extended by class Y is inaccessible
# R8 package-scoped optimization can create them (it makes a base type package-private inside
# its own scope, which breaks subclasses optimized in another scope) - that is exactly how
# version 1.1 of this app died on launch.
#
# Usage:
#   powershell -NoProfile -ExecutionPolicy Bypass -File tools\check_r8_access.ps1 -Apk app\build\outputs\apk\release\app-release.apk
#
# Exit code is 0 when clean, 1 when violations were found.
param(
    [Parameter(Mandatory = $true)][string]$Apk,
    [string]$DexDump = 'D:\androidSdk\Sdk\build-tools\36.0.0\dexdump.exe'
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression.FileSystem

if (-not (Test-Path $DexDump)) {
    throw "dexdump not found: $DexDump (pass -DexDump with your build-tools path)"
}

$work = Join-Path ([System.IO.Path]::GetTempPath()) ('dexcheck_' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $work | Out-Null

try {
    $zip = [IO.Compression.ZipFile]::OpenRead((Resolve-Path $Apk))
    $dexes = @()
    try {
        foreach ($entry in $zip.Entries) {
            if ($entry.FullName -match '^classes\d*\.dex$') {
                $target = Join-Path $work $entry.FullName
                [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $target, $true)
                $dexes += $target
            }
        }
    } finally { $zip.Dispose() }

    $flags = @{}
    $supers = @{}
    $ifaces = @{}

    foreach ($dex in $dexes) {
        $text = & $DexDump $dex 2>&1 | Out-String
        $current = $null
        $inIfaces = $false
        foreach ($line in ($text -split "`r?`n")) {
            if ($line -match "Class descriptor\s+:\s+'(?<d>[^']+)'") {
                $current = $Matches['d']
                $inIfaces = $false
                continue
            }
            if ($null -eq $current) { continue }

            if ($line -match 'Access flags\s+:\s+(?<hex>0x[0-9a-fA-F]+)') {
                $flags[$current] = [Convert]::ToInt32($Matches['hex'], 16)
                continue
            }
            if ($line -match "Superclass\s+:\s+'(?<s>[^']+)'") {
                $supers[$current] = $Matches['s']
                continue
            }
            if ($line -match '^\s*Interfaces\s*:') { $inIfaces = $true; continue }
            if ($inIfaces -and $line -match "^\s*#\d+\s*:\s*'(?<i>[^']+)'") {
                if (-not $ifaces.ContainsKey($current)) { $ifaces[$current] = @() }
                $ifaces[$current] += $Matches['i']
                continue
            }
            if ($inIfaces -and $line -match '^\s*(Static fields|Instance fields|Direct methods)') { $inIfaces = $false }
        }
    }

    function Test-Public([string]$descriptor) {
        if (-not $flags.ContainsKey($descriptor)) { return $null }
        return (($flags[$descriptor] -band 0x1) -ne 0)
    }

    function Get-Package([string]$descriptor) {
        $name = $descriptor.Trim('L', ';')
        $idx = $name.LastIndexOf('/')
        if ($idx -lt 0) { return '' }
        return $name.Substring(0, $idx)
    }

    # Only cross-package pairs can really throw; package-private access inside one package is
    # perfectly legal (kotlin stdlib's FooKt -> FooKt__BarKt facades rely on it).
    $violations = @()
    foreach ($cls in $flags.Keys) {
        $super = $supers[$cls]
        if ($super -and $super -ne 'Ljava/lang/Object;') {
            $vis = Test-Public $super
            if ($vis -eq $false -and (Get-Package $cls) -ne (Get-Package $super)) {
                $violations += [pscustomobject]@{ Class = $cls; Kind = 'superclass'; Inaccessible = $super }
            }
        }
        if ($ifaces.ContainsKey($cls)) {
            foreach ($iface in $ifaces[$cls]) {
                $vis = Test-Public $iface
                if ($vis -eq $false -and (Get-Package $cls) -ne (Get-Package $iface)) {
                    $violations += [pscustomobject]@{ Class = $cls; Kind = 'interface'; Inaccessible = $iface }
                }
            }
        }
    }

    "dex files : $($dexes.Count)"
    "classes   : $($flags.Count)"
    if ($violations.Count -eq 0) {
        'RESULT: OK - no inaccessible superclass or interface'
        exit 0
    } else {
        "RESULT: $($violations.Count) inaccessible type pairs"
        $violations | Select-Object -First 25 | Format-Table -AutoSize
        exit 1
    }
} finally {
    Remove-Item $work -Recurse -Force -ErrorAction SilentlyContinue
}
