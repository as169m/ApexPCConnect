<#
.SYNOPSIS
    Publishes a self-contained single-file Windows x64 executable of Apex Connect Desktop.
    Output: windows\dist\Apex.Connect.Desktop.exe
#>
$ErrorActionPreference = "Stop"
$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$proj = Join-Path $scriptDir "src\Apex.Connect.Desktop\Apex.Connect.Desktop.csproj"
$outDir = Join-Path $scriptDir "dist"

Write-Host "Publishing self-contained Windows x64 Apex Connect Desktop..." -ForegroundColor Cyan
dotnet publish $proj `
    -c Release `
    -r win-x64 `
    --self-contained true `
    -p:PublishSingleFile=true `
    -p:IncludeNativeLibrariesForSelfExtract=true `
    -o $outDir

Write-Host "`nDone! Ready-to-use Windows executable created at:" -ForegroundColor Green
Write-Host (Join-Path $outDir "Apex.Connect.Desktop.exe") -ForegroundColor Yellow
