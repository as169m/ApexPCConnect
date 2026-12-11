using System.Net;
using System.Net.Sockets;
using System.Windows;
using Apex.Connect.Core;
using Apex.Connect.Protocol;

namespace Apex.Connect.Desktop;

public partial class MainWindow : Window
{
    private readonly WindowsDeviceIdentity _identity = new();
    private readonly WindowsControlHost _host;

    public MainWindow()
    {
        InitializeComponent();
        _host = new WindowsControlHost(_identity);
        FingerprintBox.Text = _identity.Fingerprint;
        RefreshInvite();
        Loaded += async (_, _) => await _host.StartAsync(ProtocolConstants.DefaultControlPort);
        Closing += async (_, _) => await _host.DisposeAsync();
    }

    private void RefreshInvite()
    {
        var ip = ResolveLocalLanIp();
        InvitePayloadBox.Text = _identity.CreatePairingInvitationJson(ip, ProtocolConstants.DefaultControlPort);
    }

    private void OnRefreshInviteClick(object sender, RoutedEventArgs e) => RefreshInvite();

    private void OnEmergencyStopClick(object sender, RoutedEventArgs e)
    {
        _host.ActivateEmergencyStop();
        HostStatusText.Text = "EMERGENCY STOP ACTIVE — All remote input, sessions, and transfers halted.";
    }

    private static string ResolveLocalLanIp()
    {
        foreach (var addr in Dns.GetHostAddresses(Dns.GetHostName()))
        {
            if (addr.AddressFamily == AddressFamily.InterNetwork && !IPAddress.IsLoopback(addr))
                return addr.ToString();
        }
        return "127.0.0.1";
    }
}
