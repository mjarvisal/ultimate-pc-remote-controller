using System;
using System.Drawing;
using System.Globalization;
using System.Linq;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;
using Microsoft.Win32;

namespace UltimateRemote;

internal sealed partial class MainWindow : Form
{
    private static readonly Color Ink = Color.FromArgb(24, 40, 56);
    private static readonly Color Teal = Color.FromArgb(0, 100, 91);
    private static readonly Color Muted = Color.FromArgb(75, 96, 114);
    private static readonly Color StopColor = Color.FromArgb(159, 49, 48);

    private readonly Host host;
    private readonly FocusHints hints;
    private readonly ComboBox address = new() { DropDownStyle = ComboBoxStyle.DropDownList, Width = 235, AccessibleName = "Local interface address" };
    private readonly NumericUpDown port = new() { Minimum = 1024, Maximum = 65535, Value = 47381, Width = 91, AccessibleName = "TCP port" };
    private readonly Button rescan = ActionButton("Refresh");
    private readonly Button listen = ActionButton("Start listening", true);
    private readonly Button qr = ActionButton("Pair with QR", true);
    private readonly Button pair = ActionButton("Pair with PIN");
    private readonly Label status = Line("Stopped", FontStyle.Bold);
    private readonly Label detail = Line("Choose your LAN or VPN address. Up to four phones can connect at once.");
    private readonly Label waiting = Line("Pairing is closed.");
    private readonly CheckBox relay = Option("Use service relay");
    private readonly CheckBox bluetooth = Option("Bluetooth (RFCOMM)");
    private readonly CheckBox preview = Option("Share screen");
    private readonly CheckBox autoKeys = Option("Keyboard hints");
    private readonly ComboBox gamepad = new()
    {
        DropDownStyle = ComboBoxStyle.DropDownList, Width = 260, AccessibleName = "Gamepad output"
    };
    private readonly Label gamepadInfo = Line("");
    private readonly System.Windows.Forms.Timer tick = new() { Interval = 500 };
    private bool running, connected, closing;
    private long pairUntil;
    private decimal directPort = 47381, relayPort = 47382;
    private string? directAddress;
    private Form? approval;
    private int epoch;

    internal MainWindow(Host host)
    {
        this.host = host;
        hints = new FocusHints(host);
        autoKeys.CheckedChanged += (_, _) => hints.Enable(connected && autoKeys.Checked);
        Text = "Ultimate PC Remote";
        Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath);
        StartPosition = FormStartPosition.CenterScreen;
        AutoScaleDimensions = new SizeF(96, 96);
        AutoScaleMode = AutoScaleMode.Dpi;
        BackColor = Color.White;
        ForeColor = Ink;
        Font = new Font("Segoe UI", 10);
        MinimumSize = new Size(625, 470);
        ClientSize = new Size(895, 790);

        var scroll = new Panel { Dock = DockStyle.Fill, AutoScroll = true };
        var body = Stack(22);
        scroll.Controls.Add(body);
        Controls.Add(scroll);

        var title = Line("Ultimate PC Remote", FontStyle.Bold, 18);
        status.Margin = new Padding(18, 12, 0, 0);
        body.Controls.Add(Row(title, status));
        detail.ForeColor = Muted;
        detail.MaximumSize = new Size(750, 0);
        body.Controls.Add(detail);
        body.Controls.Add(Heading("Connection"));
        body.Controls.Add(Row(address, Line("TCP"), port, rescan, listen, relay));
        body.Controls.Add(Row(bluetooth, autoKeys));
        body.Controls.Add(Line("For keyboard hints also enable Follow Windows text focus on Android."));
        gamepad.Items.AddRange(["Off", "Xbox 360 (ViGEmBus)", "Windows injection + key fallback"]);
        gamepad.SelectedIndexChanged += (_, _) => UpdateGamepadInfo();
        gamepad.SelectedIndex = 0;
        gamepadInfo.MaximumSize = new Size(385, 0);
        body.Controls.Add(Row(Line("Gamepad output"), gamepad, gamepadInfo));
        body.Controls.Add(Row(preview, monitors));
        body.Controls.Add(Row(gdiCompatibility, Line("Preview encoder"), videoEncoder, detectFfmpeg, chooseFfmpeg));
        body.Controls.Add(shareInfo);
        InitDisplays();
        body.Controls.Add(Heading("Pair this PC"));
        body.Controls.Add(Line("Pairing pauses desktop control and preview. Connected Xbox gamepads keep working."));
        body.Controls.Add(Row(Line("PC fingerprint", FontStyle.Bold), Fingerprint(host.Fingerprint)));
        body.Controls.Add(Row(qr, pair, waiting));
        body.Controls.Add(Heading("Startup and recovery"));
        body.Controls.Add(Row(login,hidden,restore));
        body.Controls.Add(Row(recover,admin));
        body.Controls.Add(Line("Settings apply on next launch. Close hides to tray. Use Exit in the tray to quit."));
        AddPeerControls(body);

        RefreshAddresses();
        ReloadPeers();
        ShowState();
        rescan.Click += (_, _) => RefreshAddresses();
        relay.CheckedChanged += (_, _) =>
        {
            if (relay.Checked)
            {
                directAddress = address.Text;
                directPort = port.Value;
                address.SelectedItem = IPAddress.Loopback.ToString();
                port.Value = relayPort;
                detail.Text = "Relay mode. Match this local port to the Windows service desktop port.";
            }
            else
            {
                relayPort = port.Value;
                port.Value = directPort;
                address.SelectedIndex = Math.Max(0, address.Items.IndexOf(directAddress ?? ""));
                detail.Text = "Direct mode. Connect Android to this PC address and port.";
            }
            ShowState();
        };
        listen.Click += (_, _) => { pendingAddress=null; if (running) {wantListening=false; Stop("Stopped.");} else Start(); SaveConfig(); };
        qr.Click += (_, _) => BeginQrPairing();
        pair.Click += (_, _) => BeginPairing();
        tick.Tick += (_, _) => CountDown();
        host.Status += OnStatus;
        host.ConnectionChanged += OnConnection;
        host.Pairing += Ask;
        host.QrApproval += AskQr;
        SystemEvents.SessionSwitch += SessionChanged;
        SystemEvents.PowerModeChanged += PowerChanged;
        SystemEvents.DisplaySettingsChanged += DisplayChanged;
    }

    private static Label Line(string text, FontStyle style = FontStyle.Regular, int size = 10) => new()
    {
        AutoSize = true, Text = text, UseMnemonic = false, ForeColor = Ink, Font = new Font("Segoe UI", size, style),
        Margin = new Padding(3, 7, 5, 5)
    };

    private static Label Heading(string text)
    {
        var label = Line(text, FontStyle.Bold, 12);
        label.Margin = new Padding(3, 16, 0, 4);
        return label;
    }

    private static Label Fingerprint(string hash) => new()
    {
        Text = string.Join("  ", hash.Chunk(4).Select(group => new string(group))),
        Font = new Font("Consolas", 12, FontStyle.Bold), ForeColor = Teal,
        Margin = new Padding(4, 7, 4, 4), AutoSize = true, UseMnemonic = false
    };

    private static TableLayoutPanel Stack(int padding) => new()
    {
        ColumnCount = 1, Dock = DockStyle.Top, AutoSize = true,
        AutoSizeMode = AutoSizeMode.GrowAndShrink, Padding = new Padding(padding),
        GrowStyle = TableLayoutPanelGrowStyle.AddRows, ColumnStyles = { new ColumnStyle(SizeType.Percent, 100) }
    };

    private static FlowLayoutPanel Row(params Control[] controls)
    {
        var row = new FlowLayoutPanel
        {
            AutoSize = true, Dock = DockStyle.Fill, Margin = Padding.Empty,
            AutoSizeMode = AutoSizeMode.GrowAndShrink
        };
        row.Controls.AddRange(controls);
        return row;
    }

    private static CheckBox Option(string text) => new() { Text = text, AutoSize = true, Margin = new Padding(4, 8, 12, 1) };

    private static Button ActionButton(string text, bool main = false) => new()
    {
        Text = text, FlatStyle = FlatStyle.Flat, AutoSize = true, AutoSizeMode = AutoSizeMode.GrowAndShrink,
        Padding = new Padding(10, 2, 10, 2), Cursor = Cursors.Hand, UseVisualStyleBackColor = false,
        BackColor = main ? Teal : Color.White, ForeColor = main ? Color.White : Ink,
        FlatAppearance = { BorderColor = main ? Teal : Color.FromArgb(161, 181, 189) }
    };

    private static string[] InterfaceAddresses() => NetworkInterface.GetAllNetworkInterfaces()
        .Where(net => net.OperationalStatus == OperationalStatus.Up)
        .SelectMany(net => net.GetIPProperties().UnicastAddresses)
        .Select(ip => ip.Address)
        .Where(ip => !IPAddress.IsLoopback(ip) && !ip.IsIPv6LinkLocal &&
            ip.AddressFamily is AddressFamily.InterNetwork or AddressFamily.InterNetworkV6)
        .OrderBy(ip => ip.AddressFamily).Select(ip => ip.ToString()).Distinct().ToArray();

    private void RefreshAddresses()
    {
        var previous = address.Text;
        address.Items.Clear();
        try
        {
            address.Items.AddRange(InterfaceAddresses());
        }
        catch (NetworkInformationException ex) { detail.Text = ex.Message; }
        address.Items.Add(IPAddress.Loopback.ToString());
        address.SelectedIndex = Math.Max(0, address.Items.IndexOf(previous));
    }

    private static string DeviceName(string name) =>
        new(name.Where(c => !char.IsControl(c) && char.GetUnicodeCategory(c) != UnicodeCategory.Format).Take(48).ToArray());

    private void Start()
    {
        try
        {
            host.RelayMode = relay.Checked;
            host.AllowPreview = preview.Checked;
            host.GamepadOutput = (GamepadMode)gamepad.SelectedIndex;
            host.Start(address.Text, (int)port.Value, bluetooth.Checked);
            wantListening = running = true;
            detail.Text = $"Listening on {address.Text}  ·  TCP {(int)port.Value}. Open pairing to add a controller.";
            ShowState();
        }
        catch (Exception ex) { Stop(ex.Message); }
    }

    private void Stop(string reason)
    {
        Interlocked.Increment(ref epoch);
        running = connected = false;
        pairUntil = qrAckUntil = 0;
        qrAckFingerprint = null;
        hints.Enable(false);
        approval?.Close();
        relayPicker?.Close();
        qrWindow?.Close();
        host.Stop();
        detail.Text = reason;
        ShowState();
    }

    private void ShowState()
    {
        status.ForeColor = running ? Teal : Muted;
        listen.Text = running ? "Stop listening" : "Start listening";
        listen.BackColor = listen.FlatAppearance.BorderColor = running ? StopColor : Teal;
        address.Enabled = rescan.Enabled = !running && !relay.Checked;
        port.Enabled = relay.Enabled = bluetooth.Enabled = gamepad.Enabled = !running;
        CountDown();
    }

    private void BeginPairing()
    {
        if (!running || !pair.Enabled) return;
        try
        {
            if (pairUntil != 0)
            {
                pairUntil = 0;
                host.CancelPairing();
                CountDown();
                return;
            }
            host.OpenPairing();
            pairUntil = Environment.TickCount64 + 90_000;
            CountDown();
        }
        catch (Exception ex) { detail.Text = ex.Message; }
    }

    private void UpdateGamepadInfo()
    {
        gamepadInfo.ForeColor = connected ? Ink : Muted;
        gamepadInfo.Text = (GamepadMode)gamepad.SelectedIndex switch
        {
            GamepadMode.Xbox360 => "One Xbox pad per phone through ViGEmBus. No keyboard fallback.",
            GamepadMode.Windows => "Desktop owner only. May send keyboard keys.",
            _ => "Gamepad input disabled."
        };
    }

    private void CountDown()
    {
        long now = Environment.TickCount64;
        var clients = host.Clients;
        status.Text = !running ? "Stopped" : clients.Count == 0 ? "Listening" : $"{clients.Count} of 4 connected";
        int seconds = (int)(Math.Clamp(pairUntil - now, 0L, 90_000L) + 999) / 1000;
        bool confirmed = qrAckFingerprint != null && clients.Any(c => c.Fingerprint == qrAckFingerprint);
        if (qrAckUntil != 0 && (confirmed || now >= qrAckUntil))
        {
            if (!confirmed) detail.Text = "No pairing confirmation received. Try pairing again.";
            qrAckUntil = 0;
            qrAckFingerprint = null;
        }
        if (seconds == 0 && pairUntil != 0 && qrWindow == null)
        {
            pairUntil = 0;
            host.CancelPairing();
            clients = host.Clients;
        }
        RefreshClientState(clients);
        RefreshShareInfo();
        bool pairing = seconds > 0 || qrAckUntil != 0;
        tick.Enabled = pairing || connected;
        UpdateGamepadInfo();
        bool pinOpen = seconds > 0 && qrWindow == null;
        bool canPair = running && !pairing && qrWindow == null && clients.Count < 4;
        pair.Enabled = pinOpen || canPair;
        pair.Text = pinOpen ? "Cancel PIN pairing" : "Pair with PIN";
        qr.Enabled = canPair && (relay.Checked || CanAdvertise(address.Text));
        waiting.Text = qrAckUntil != 0 ? "Finishing QR pairing…" :
            seconds > 0 ? $"Open for {seconds} s. Start pairing on your phone." :
            !running ? "Start listening to pair a device." :
            clients.Count >= 4 ? "Four phones connected. Disconnect one to pair another." :
            !relay.Checked && !CanAdvertise(address.Text) ? "QR needs a LAN or VPN address." :
            "One request within 90 seconds.";
        qrWindow?.Countdown(seconds);
        if (seconds == 0) approval?.Close();
    }

    internal void NotifyPadFallback() => Post(() =>
    {
        if (running) detail.Text = "Windows Precision Touchpad is unavailable. Using mouse, taps and two-finger scrolling.";
    });

    private void OnStatus(string message) => Post(() =>
    {
        if (running) detail.Text = message;
        try { ReloadPeers(); CountDown(); } catch (Exception ex) { detail.Text = ex.Message; }
    });

    private void OnConnection(bool active) => Post(() =>
    {
        connected = running && active;
        hints.Enable(connected && autoKeys.Checked);
        ShowState();
    });

    private Task<string?> Ask(string name, string fingerprint)
    {
        var answer = new TaskCompletionSource<string?>(TaskCreationOptions.RunContinuationsAsynchronously);
        int requested = Volatile.Read(ref epoch);
        if (!Post(() =>
        {
            string? result = null;
            try
            {
                if (!running || qrWindow != null || approval != null || epoch != requested || pairUntil <= Environment.TickCount64) return;
                result = ShowApproval(name, fingerprint);
                if (!running || epoch != requested || pairUntil <= Environment.TickCount64) result = null;
                if (result == null && running && epoch == requested && pairUntil != 0) host.CancelPairing();
                pairUntil = 0;
                CountDown();
            }
            finally { answer.TrySetResult(result); }
        })) answer.TrySetResult(null);
        return answer.Task;
    }

    private string? ShowApproval(string name, string fingerprint)
    {
        using var dialog = new Form
        {
            StartPosition = FormStartPosition.CenterParent, FormBorderStyle = FormBorderStyle.FixedDialog,
            MaximizeBox = false, MinimizeBox = false, ShowInTaskbar = false, AutoSize = true,
            AutoSizeMode = AutoSizeMode.GrowAndShrink, BackColor = Color.White, Font = Font, Text = "Pair with PIN"
        };
        var body = Stack(20);
        body.Dock = DockStyle.None;
        body.ColumnStyles.Clear();
        body.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
        body.Controls.Add(Line($"Allow {DeviceName(name)} to control this PC?", FontStyle.Bold, 13));
        body.Controls.Add(Line("Compare this PC fingerprint with the one on your phone."));
        body.Controls.Add(Fingerprint(host.Fingerprint));
        var match = Option("The PC fingerprints match exactly");
        body.Controls.Add(match);
        body.Controls.Add(Heading("Enter the eight digits shown on the phone"));
        var pin = new TextBox
        {
            MaxLength = 8, Width = 180, UseSystemPasswordChar = true,
            AccessibleName = "Phone pairing PIN", Font = new Font("Consolas", 16)
        };
        body.Controls.Add(pin);
        var allow = ActionButton("Approve", true);
        allow.DialogResult = DialogResult.OK;
        allow.Enabled = false;
        var deny = ActionButton("Deny");
        deny.DialogResult = DialogResult.Cancel;
        void ValidatePin() => allow.Enabled = match.Checked && pin.Text.Length == 8 && pin.Text.All(char.IsAsciiDigit);
        pin.TextChanged += (_, _) => ValidatePin();
        match.CheckedChanged += (_, _) => ValidatePin();
        body.Controls.Add(Row(allow, deny));
        var phone = Line("Phone key  " + fingerprint);
        phone.ForeColor = Muted;
        phone.MaximumSize = new Size(475, 0);
        body.Controls.Add(phone);
        dialog.Controls.Add(body);
        dialog.CancelButton = deny;
        approval = dialog;
        // A timeout or a lost transport can end the invitation while this
        // local approval dialog is still on screen.
        host.LocalApproval = true;
        try
        {
            if (WindowState == FormWindowState.Minimized) WindowState = FormWindowState.Normal;
            return dialog.ShowDialog(this) == DialogResult.OK && allow.Enabled ? pin.Text : null;
        }
        finally { pin.Clear(); approval = null; host.LocalApproval = false; }
    }

    private bool Post(Action action)
    {
        if (closing || !IsHandleCreated || IsDisposed) return false;
        try { BeginInvoke((Action)(() => { if (!closing) action(); })); return true; }
        catch (InvalidOperationException) { return false; }
    }

    private void SessionChanged(object sender, SessionSwitchEventArgs e)
    {
        if (e.Reason is SessionSwitchReason.SessionLock or SessionSwitchReason.SessionLogoff
            or SessionSwitchReason.ConsoleDisconnect or SessionSwitchReason.RemoteDisconnect)
            Post(() => {retry.Stop(); Stop("Session changed. Start listening again when ready.");});
    }

    private void PowerChanged(object sender, PowerModeChangedEventArgs e)
    {
        if (e.Mode == PowerModes.Suspend) Post(() => {retry.Stop(); Stop("Stopped for sleep.");});
    }

    protected override void OnFormClosed(FormClosedEventArgs e)
    {
        SaveConfig();
        closing = true;
        retry.Dispose();
        tray.Visible=false;
        tray.ContextMenuStrip?.Dispose();
        tray.Dispose();
        host.Status -= OnStatus;
        host.ConnectionChanged -= OnConnection;
        host.Pairing -= Ask;
        host.QrApproval -= AskQr;
        SystemEvents.SessionSwitch -= SessionChanged;
        SystemEvents.PowerModeChanged -= PowerChanged;
        SystemEvents.DisplaySettingsChanged -= DisplayChanged;
        topologyTimer.Dispose();
        Stop("Stopped.");
        tick.Dispose();
        hints.Dispose();
        base.OnFormClosed(e);
    }
}
