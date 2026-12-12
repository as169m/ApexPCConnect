<#
.SYNOPSIS
    Adds scoped inbound Windows Defender Firewall rules strictly on the PRIVATE network profile
    for Apex Connect local LAN communication (TCP 51420-51421, UDP 51422).
    Never disables Windows Firewall and never opens Public networks.
#>
#Requires -RunAsAdministrator
$ErrorActionPreference = "Stop"

Write-Host "Configuring Apex Connect Private-LAN Firewall rules..." -ForegroundColor Cyan

$rules = @(
    @{ Name = "Apex Connect Control & Transfer (Private TCP)"; Protocol = "TCP"; LocalPort = "51420-51421" },
    @{ Name = "Apex Connect LAN Discovery (Private UDP)";      Protocol = "UDP"; LocalPort = "51422" }
)

foreach ($r in $rules) {
    $existing = Get-NetFirewallRule -DisplayName $r.Name -ErrorAction SilentlyContinue
    if ($existing) {
        Remove-NetFirewallRule -DisplayName $r.Name
    }
    New-NetFirewallRule `
        -DisplayName $r.Name `
        -Direction Inbound `
        -Action Allow `
        -Protocol $r.Protocol `
        -LocalPort $r.LocalPort `
        -Profile Private `
        -Description "Allows local-network Apex Connect phone-to-PC pairing and communication strictly on Private LAN." | Out-Null
    Write-Host "  [OK] $($r.Name) -> $($r.Protocol) $($r.LocalPort) (Private only)" -ForegroundColor Green
}

Write-Host "`nDone! Ensure your Wi-Fi network in Windows Settings is set to 'Private network'." -ForegroundColor Yellow
