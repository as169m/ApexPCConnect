@echo off
setlocal
echo ======================================================
echo   Apex Connect Desktop (Windows Companion - .NET 8)
echo ======================================================
where dotnet >nul 2>nul
if %ERRORLEVEL% NEQ 0 (
    echo [ERROR] .NET 8 SDK not found. Download from https://dotnet.microsoft.com/download/dotnet/8.0
    pause
    exit /b 1
)
echo Building and launching Apex Connect Desktop...
dotnet run --project "%~dp0src\Apex.Connect.Desktop\Apex.Connect.Desktop.csproj" -c Release
if %ERRORLEVEL% NEQ 0 (
    echo [ERROR] Build or launch failed. Check the output above.
    pause
)
endlocal
