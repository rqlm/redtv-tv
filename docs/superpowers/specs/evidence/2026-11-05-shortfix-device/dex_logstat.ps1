param([string]$Apk, [string]$OutFile)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [IO.Compression.ZipFile]::OpenRead([IO.Path]::GetFullPath($Apk))
$e = $zip.Entries | Where-Object { $_.FullName -eq 'classes.dex' } | Select-Object -First 1
$tmp = Join-Path $env:TEMP ('dexdump_' + [IO.Path]::GetRandomFileName() + '.dex')
[IO.Compression.ZipFileExtensions]::ExtractToFile($e, $tmp, $true)
$zip.Dispose()
"classes.dex extracted = $((Get-Item $tmp).Length) B"

$dd = Get-ChildItem "C:\Users\Administrator\AppData\Local\Android\Sdk\build-tools" -Directory |
    Sort-Object Name -Descending | Select-Object -First 1
$exe = Join-Path $dd.FullName 'dexdump.exe'
"using $exe"

# dexdump prints method refs as  Landroid/util/Log;.println:(...)I  -> semicolon before method, colon before descriptor
$calls = @(& $exe -d $tmp 2>$null | Select-String -Pattern 'android/util/Log;\.(v|d|i|w|e|wtf|println):\(' |
    ForEach-Object { $_.Line })
"total Log.* dex call sites = $($calls.Count)"
$res = @()
foreach ($lvl in @('v','d','i','w','e','wtf','println')) {
    $pat = 'android/util/Log;\.' + $lvl + ':\('
    $n = @($calls | Where-Object { $_ -match $pat }).Count
    $res += "Log.$lvl = $n"
}
$res += "classes.dex size = $((Get-Item $tmp).Length) B"
$res | ForEach-Object { $_ }
Remove-Item $tmp -Force
$res -join "`r`n" | Out-File -FilePath $OutFile -Encoding utf8
