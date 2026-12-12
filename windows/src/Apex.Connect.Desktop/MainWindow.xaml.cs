using System.Diagnostics;
using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using Apex.Connect.Core;
using Apex.Connect.Protocol;
using Microsoft.Win32;

namespace Apex.Connect.Desktop;

public partial class MainWindow : Window
{
    private readonly WindowsPersistenceStore _store;
    private readonly WindowsDeviceIdentity _identity;
    private readonly WindowsControlHost _host;
    private readonly WindowsLanDiscoveryService _discovery;
    private PendingIncomingPairing? _currentPendingPairing;
    private string _selectedLanIp;

    public MainWindow()
    {
        InitializeComponent();

        _store = new WindowsPersistenceStore();
        _identity = _store.LoadOrCreateIdentity();
        _host = new WindowsControlHost(_identity, _store);
        _selectedLanIp = WindowsLanNetworkHelper.GetPreferredLanIp();
        _discovery = new WindowsLanDiscoveryService(_identity, () => _selectedLanIp, ProtocolConstants.DefaultControlPort);

        FingerprintBox.Text = _identity.Fingerprint;
        ReceiveFolderPathText.Text = $"Receive Directory: {_store.ReceiveDirectory}";

        PopulateLanInterfaces();
        WireHostEvents();
        RefreshInvite();
        RefreshAllLists();
        RefreshLocalTelemetryDisplay();

        Loaded += async (_, _) =>
        {
            await _host.StartAsync(ProtocolConstants.DefaultControlPort);
            await _discovery.StartAsync();
            Dispatcher.Invoke(() =>
            {
                HostStatusText.Text = $"Listening on {_selectedLanIp}:{ProtocolConstants.DefaultControlPort} (TCP) & UDP {ProtocolConstants.DefaultDiscoveryUdpPort} • Private LAN only";
                SidebarNetworkStatus.Text = $"{_selectedLanIp}:{ProtocolConstants.DefaultControlPort}";
            });
        };

        Closing += async (_, _) =>
        {
            await _discovery.DisposeAsync();
            await _host.DisposeAsync();
        };
    }

    private void WireHostEvents()
    {
        _host.PairingRequested += pending => Dispatcher.Invoke(() =>
        {
            _currentPendingPairing = pending;
            IncomingPairingPeerText.Text = $"{pending.PeerDisplayName} ({pending.PeerPlatform})";
            IncomingPairingSasText.Text = pending.SasCode;
            IncomingPairingCard.Visibility = Visibility.Visible;
            SwitchPanel("Dashboard");
            Activate();
        });

        _host.ActivePeerChanged += peer => Dispatcher.Invoke(() =>
        {
            if (peer == null)
            {
                SidebarPeerStatus.Text = "No Phone Connected";
                SidebarPeerStatus.Foreground = new SolidColorBrush(Color.FromRgb(0xF5, 0x9E, 0x0B));
                ActiveSessionTitle.Text = "Waiting for Android connection on LAN";
                ActiveSessionDetail.Text = "Open Apex Connect on Android → Devices → tap this PC or enter the LAN IP below.";
            }
            else
            {
                SidebarPeerStatus.Text = $"Connected: {peer.DisplayName}";
                SidebarPeerStatus.Foreground = new SolidColorBrush(Color.FromRgb(0x22, 0xC5, 0x5E));
                ActiveSessionTitle.Text = $"Connected to {peer.DisplayName}";
                ActiveSessionDetail.Text = $"Authenticated ECDSA P-256 session from {peer.RemoteIp} • Heartbeat active";
            }
        });

        _host.ClipboardReceived += (from, text) => Dispatcher.Invoke(() =>
        {
            ClipboardInboxList.Items.Insert(0, $"[CLIPBOARD] {from}: {text}");
        });

        _host.LinkReceived += (from, url) => Dispatcher.Invoke(() =>
        {
            ClipboardInboxList.Items.Insert(0, $"[LINK] {from}: {url}");
        });

        _host.TransferUpdated += transfer => Dispatcher.Invoke(() =>
        {
            var entry = $"[{transfer.Direction}] {transfer.FileName} • {transfer.Status} ({transfer.BytesTransferred}/{transfer.TotalBytes} B)";
            TransfersList.Items.Insert(0, entry);
        });

        _host.BuildUpdated += build => Dispatcher.Invoke(() =>
        {
            BuildLogsList.Items.Insert(0, $"[{build.Status}] {build.WorkspaceName} ({build.TaskId})\n{build.SanitizedLog}\n");
        });

        _host.StateChanged += () => Dispatcher.Invoke(RefreshAllLists);
    }

    private void PopulateLanInterfaces()
    {
        var interfaces = WindowsLanNetworkHelper.GetActiveLanInterfaces();
        LanInterfaceCombo.Items.Clear();
        if (interfaces.Count == 0)
        {
            LanInterfaceCombo.Items.Add(new LanInterfaceInfo("Loopback", "127.0.0.1", "255.255.255.255", false));
        }
        else
        {
            foreach (var iface in interfaces) LanInterfaceCombo.Items.Add(iface);
        }
        LanInterfaceCombo.SelectedIndex = 0;
    }

    private void OnLanInterfaceChanged(object sender, SelectionChangedEventArgs e)
    {
        if (LanInterfaceCombo.SelectedItem is LanInterfaceInfo info)
        {
            _selectedLanIp = info.IpAddress;
            RefreshInvite();
            if (_host.IsListening)
            {
                HostStatusText.Text = $"Listening on {_selectedLanIp}:{ProtocolConstants.DefaultControlPort} (TCP) & UDP {ProtocolConstants.DefaultDiscoveryUdpPort} • Private LAN only";
                SidebarNetworkStatus.Text = $"{_selectedLanIp}:{ProtocolConstants.DefaultControlPort}";
            }
        }
    }

    private void RefreshInvite()
    {
        InvitePayloadBox.Text = _host.GenerateAndRegisterInvitation(_selectedLanIp, ProtocolConstants.DefaultControlPort);
    }

    private void RefreshAllLists()
    {
        // Paired Devices & Capabilities
        PairedDevicesListPanel.Children.Clear();
        var peers = _store.GetTrustedPeers();
        if (peers.Count == 0)
        {
            PairedDevicesListPanel.Children.Add(new TextBlock
            {
                Text = "No paired Android devices yet. Pair from Android using LAN Discovery, Manual IP, or the 180s Pairing Invitation JSON.",
                Foreground = new SolidColorBrush(Color.FromRgb(0x94, 0xA3, 0xB8)),
                TextWrapping = TextWrapping.Wrap
            });
        }
        else
        {
            foreach (var peer in peers)
            {
                PairedDevicesListPanel.Children.Add(BuildPeerCard(peer));
            }
        }

        // Authorized Folders
        AuthorizedFoldersList.Items.Clear();
        foreach (var folder in _store.GetAuthorizedFolders())
            AuthorizedFoldersList.Items.Add(folder);

        // Audit Log
        AuditLogList.Items.Clear();
        foreach (var ev in _store.GetAuditEvents())
        {
            var ts = DateTimeOffset.FromUnixTimeMilliseconds(ev.TimestampMs).LocalDateTime.ToString("HH:mm:ss");
            AuditLogList.Items.Add($"[{ts}] [{ev.Severity}] {ev.EventType}: {ev.Summary}");
        }
    }

    private Border BuildPeerCard(TrustedPeerRecord peer)
    {
        var card = new Border
        {
            Background = new SolidColorBrush(Color.FromRgb(0x13, 0x1F, 0x33)),
            BorderBrush = new SolidColorBrush(Color.FromRgb(0x24, 0x32, 0x44)),
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(10),
            Padding = new Thickness(14),
            Margin = new Thickness(0, 0, 0, 12)
        };

        var root = new StackPanel();
        root.Children.Add(new TextBlock
        {
            Text = $"{peer.DisplayName} ({(peer.Revoked ? "REVOKED" : "TRUSTED")})",
            FontSize = 15,
            FontWeight = FontWeights.Bold,
            Foreground = new SolidColorBrush(peer.Revoked ? Color.FromRgb(0xEF, 0x44, 0x44) : Color.FromRgb(0xF8, 0xFA, 0xFC))
        });
        root.Children.Add(new TextBlock
        {
            Text = $"Fingerprint: {peer.Fingerprint}",
            FontFamily = new FontFamily("Consolas"),
            FontSize = 11,
            Foreground = new SolidColorBrush(Color.FromRgb(0x00, 0xD9, 0xFF)),
            TextWrapping = TextWrapping.Wrap,
            Margin = new Thickness(0, 4, 0, 10)
        });

        var capWrap = new WrapPanel { Margin = new Thickness(0, 0, 0, 10) };
        var capabilityLabels = new (string Id, string Label)[]
        {
            ("system.metrics.read", "System Metrics"),
            ("file.send", "File Transfer"),
            ("clipboard.write", "Clipboard Sync"),
            ("link.share", "Link Sharing"),
            ("media.control", "Media Remote"),
            ("presentation.control", "Presentation"),
            ("remote.input", "Remote Mouse/Keyboard"),
            ("system.command.invoke", "Allowlisted Commands"),
            ("developer.workspace.open", "Developer Builds"),
            ("folder.sync", "Folder Sync")
        };

        foreach (var (capId, label) in capabilityLabels)
        {
            var cb = new CheckBox
            {
                Content = label,
                IsChecked = peer.Capabilities.TryGetValue(capId, out var on) && on,
                Foreground = new SolidColorBrush(Color.FromRgb(0xE2, 0xE8, 0xF0)),
                Margin = new Thickness(0, 0, 16, 6)
            };
            cb.Checked += (_, _) => _store.SetCapability(peer.DeviceId, capId, true);
            cb.Unchecked += (_, _) => _store.SetCapability(peer.DeviceId, capId, false);
            capWrap.Children.Add(cb);
        }
        root.Children.Add(capWrap);

        var actions = new StackPanel { Orientation = Orientation.Horizontal };
        var revokeBtn = new Button { Content = "Revoke Trust", Style = (Style)FindResource("SecondaryButtonStyle"), Margin = new Thickness(0, 0, 8, 0) };
        revokeBtn.Click += (_, _) =>
        {
            _store.RevokePeer(peer.DeviceId);
            if (_host.ActivePeer?.DeviceId == peer.DeviceId) _host.DisconnectActivePeer();
            RefreshAllLists();
        };
        var forgetBtn = new Button { Content = "Forget Device", Style = (Style)FindResource("SecondaryButtonStyle") };
        forgetBtn.Click += (_, _) =>
        {
            _store.ForgetPeer(peer.DeviceId);
            if (_host.ActivePeer?.DeviceId == peer.DeviceId) _host.DisconnectActivePeer();
            RefreshAllLists();
        };
        actions.Children.Add(revokeBtn);
        actions.Children.Add(forgetBtn);
        root.Children.Add(actions);

        card.Child = root;
        return card;
    }

    private void RefreshLocalTelemetryDisplay()
    {
        var s = WindowsTelemetryService.CaptureSnapshot();
        LiveMetricsSummary.Text =
            $"OS: {s.OsVersion}\n" +
            $"CPU: {(s.CpuPercent.HasValue ? $"{s.CpuPercent:F1}%" : "Sampling...")} ({s.CpuCoreCount} cores) • Uptime: {s.UptimeHours:F1}h\n" +
            $"Memory: {(s.MemoryUsedGb.HasValue ? $"{s.MemoryUsedGb:F1} / {s.MemoryTotalGb:F1} GB" : "Unavailable")}\n" +
            $"System Disk Free: {(s.DiskFreeGb.HasValue ? $"{s.DiskFreeGb:F1} / {s.DiskTotalGb:F1} GB" : "Unavailable")}\n" +
            $"Laptop Battery: {(s.LaptopBatteryPercent.HasValue ? $"{s.LaptopBatteryPercent}%" : "Desktop / No Battery")}";
    }

    private void OnNavClick(object sender, RoutedEventArgs e)
    {
        if (sender is Button btn && btn.Tag is string tag)
        {
            SwitchPanel(tag);
        }
    }

    private void SwitchPanel(string tag)
    {
        DashboardPanel.Visibility = tag == "Dashboard" ? Visibility.Visible : Visibility.Collapsed;
        DevicesPanel.Visibility = tag == "Devices" ? Visibility.Visible : Visibility.Collapsed;
        FilesPanel.Visibility = tag == "Files" ? Visibility.Visible : Visibility.Collapsed;
        ClipboardPanel.Visibility = tag == "Clipboard" ? Visibility.Visible : Visibility.Collapsed;
        DeveloperPanel.Visibility = tag == "Developer" ? Visibility.Visible : Visibility.Collapsed;
        SecurityPanel.Visibility = tag == "Security" ? Visibility.Visible : Visibility.Collapsed;

        var navButtons = new[] { NavDashboardBtn, NavDevicesBtn, NavFilesBtn, NavClipboardBtn, NavDeveloperBtn, NavSecurityBtn };
        foreach (var b in navButtons)
        {
            bool active = string.Equals(b.Tag?.ToString(), tag, StringComparison.Ordinal);
            b.Background = active ? new SolidColorBrush(Color.FromRgb(0x1E, 0x29, 0x3B)) : Brushes.Transparent;
            b.Foreground = new SolidColorBrush(active ? Color.FromRgb(0x00, 0xD9, 0xFF) : Color.FromRgb(0xCB, 0xD5, 0xE1));
        }

        if (tag == "Security") RefreshLocalTelemetryDisplay();
    }

    private void OnApprovePairingClick(object sender, RoutedEventArgs e)
    {
        if (_currentPendingPairing != null)
        {
            _host.ApprovePendingPairing(_currentPendingPairing.PeerDeviceId);
            _currentPendingPairing = null;
            IncomingPairingCard.Visibility = Visibility.Collapsed;
        }
    }

    private void OnRejectPairingClick(object sender, RoutedEventArgs e)
    {
        if (_currentPendingPairing != null)
        {
            _host.RejectPendingPairing(_currentPendingPairing.PeerDeviceId);
            _currentPendingPairing = null;
            IncomingPairingCard.Visibility = Visibility.Collapsed;
        }
    }

    private void OnCopyInviteClick(object sender, RoutedEventArgs e)
    {
        Clipboard.SetText(InvitePayloadBox.Text);
        StatusFooterText.Text = "Copied 180s invitation JSON";
    }

    private void OnRefreshInviteClick(object sender, RoutedEventArgs e) => RefreshInvite();

    private async void OnBroadcastBeaconClick(object sender, RoutedEventArgs e)
    {
        await _discovery.SendBroadcastBeaconAsync();
        StatusFooterText.Text = $"Broadcast LAN beacon on {_selectedLanIp}";
    }

    private async void OnPushTelemetryClick(object sender, RoutedEventArgs e)
    {
        RefreshLocalTelemetryDisplay();
        var ok = await _host.PushTelemetryToActivePeerAsync();
        StatusFooterText.Text = ok ? "Pushed live PC telemetry to phone" : "No phone connected";
    }

    private void OnDisconnectPeerClick(object sender, RoutedEventArgs e) => _host.DisconnectActivePeer();

    private void OnEmergencyStopClick(object sender, RoutedEventArgs e)
    {
        if (_host.EmergencyStopActive)
        {
            _host.ResumeOperations();
            EmergencyStopButton.Content = "EMERGENCY STOP";
            EmergencyStopButton.Background = new SolidColorBrush(Color.FromRgb(0xEF, 0x44, 0x44));
            HostStatusText.Text = $"Listening on {_selectedLanIp}:{ProtocolConstants.DefaultControlPort} (TCP) & UDP {ProtocolConstants.DefaultDiscoveryUdpPort} • Private LAN only";
            HostStatusText.Foreground = new SolidColorBrush(Color.FromRgb(0x22, 0xC5, 0x5E));
        }
        else
        {
            _host.ActivateEmergencyStop();
            EmergencyStopButton.Content = "RESUME OPERATIONS";
            EmergencyStopButton.Background = new SolidColorBrush(Color.FromRgb(0xF5, 0x9E, 0x0B));
            HostStatusText.Text = "EMERGENCY STOP ACTIVE — All remote input, sessions, and transfers halted.";
            HostStatusText.Foreground = new SolidColorBrush(Color.FromRgb(0xEF, 0x44, 0x44));
        }
    }

    private async void OnSendFileClick(object sender, RoutedEventArgs e)
    {
        if (_host.ActivePeer == null)
        {
            MessageBox.Show("Connect your Android phone first before sending a file.", "Apex Connect", MessageBoxButton.OK, MessageBoxImage.Information);
            return;
        }
        var dialog = new OpenFileDialog { Title = "Select file to send to Android phone" };
        if (dialog.ShowDialog() == true)
        {
            var sent = await _host.SendFileToActivePeerAsync(dialog.FileName);
            StatusFooterText.Text = sent ? $"Sent {Path.GetFileName(dialog.FileName)}" : "File transfer failed";
        }
    }

    private void OnOpenReceiveFolderClick(object sender, RoutedEventArgs e)
    {
        Directory.CreateDirectory(_store.ReceiveDirectory);
        Process.Start(new ProcessStartInfo { FileName = _store.ReceiveDirectory, UseShellExecute = true });
    }

    private void OnAuthorizeFolderClick(object sender, RoutedEventArgs e)
    {
        var path = AuthorizeFolderInput.Text.Trim();
        if (string.IsNullOrWhiteSpace(path)) return;
        _host.AuthorizeFolderRoot(path);
        StatusFooterText.Text = $"Authorized {path}";
    }

    private async void OnSendClipboardClick(object sender, RoutedEventArgs e)
    {
        var ok = await _host.SendClipboardToActivePeerAsync(OutboundClipOrLinkInput.Text);
        StatusFooterText.Text = ok ? "Sent clipboard snippet to Android" : "Connect phone and enter text first";
    }

    private async void OnSendLinkClick(object sender, RoutedEventArgs e)
    {
        var ok = await _host.SendLinkToActivePeerAsync(OutboundClipOrLinkInput.Text);
        StatusFooterText.Text = ok ? "Sent safe link to Android" : "Connect phone and enter an http:// or https:// URL";
    }

    private async void OnPushSystemClipboardClick(object sender, RoutedEventArgs e)
    {
        if (!Clipboard.ContainsText())
        {
            StatusFooterText.Text = "Windows clipboard has no text";
            return;
        }
        var ok = await _host.SendClipboardToActivePeerAsync(Clipboard.GetText());
        StatusFooterText.Text = ok ? "Pushed Windows clipboard to Android" : "No phone connected";
    }

    private void OnInboxItemDoubleClick(object sender, MouseButtonEventArgs e)
    {
        if (ClipboardInboxList.SelectedItem is not string item) return;
        var sep = item.IndexOf(": ", StringComparison.Ordinal);
        if (sep < 0) return;
        var value = item[(sep + 2)..];
        if (item.StartsWith("[LINK]", StringComparison.Ordinal) &&
            Uri.TryCreate(value, UriKind.Absolute, out var uri) &&
            (uri.Scheme == "http" || uri.Scheme == "https"))
        {
            Process.Start(new ProcessStartInfo { FileName = uri.ToString(), UseShellExecute = true });
        }
        else
        {
            Clipboard.SetText(value);
            StatusFooterText.Text = "Copied item to Windows clipboard";
        }
    }
}
