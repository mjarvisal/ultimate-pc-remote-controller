using System.Drawing.Drawing2D;
using System.Net;
using System.Net.Sockets;

namespace UltimateRemote;

internal sealed partial class MainWindow
{
    private QrWindow? qrWindow;
    private Form? relayPicker;
    private long qrAckUntil;
    private string? qrAckFingerprint;

    private static bool CanAdvertise(string address)
    {
        if (!IPAddress.TryParse(address, out var ip) || IPAddress.IsLoopback(ip)) return false;
        byte[] b = ip.GetAddressBytes();
        if (ip.AddressFamily == AddressFamily.InterNetwork)
            return b[0] is > 0 and < 224 && !(b[0] == 169 && b[1] == 254);
        return !ip.Equals(IPAddress.IPv6Any) && !ip.IsIPv4MappedToIPv6 && !ip.IsIPv6Multicast && !ip.IsIPv6LinkLocal;
    }

    // The LocalService relay only binds private, shared VPN or unique-local addresses.
    private static bool RelayEndpoint(string address)
    {
        var b = IPAddress.Parse(address).GetAddressBytes();
        if (b.Length == 16) return (b[0] & 0xFE) == 0xFC;
        return b[0] == 10 || (b[0] == 172 && b[1] is >= 16 and <= 31) ||
               (b[0] == 192 && b[1] == 168) || (b[0] == 100 && b[1] is >= 64 and <= 127);
    }

    // The loopback connection does not identify the relay's external interface or port.
    private bool ChooseRelayEndpoint(out string endpoint, out int externalPort)
    {
        endpoint = "";
        externalPort = 47381;
        string[] candidates = InterfaceAddresses().Where(RelayEndpoint).ToArray();
        if (candidates.Length == 0)
        {
            detail.Text = "No private LAN or VPN interface is active for the service relay.";
            return false;
        }

        using var picker = new Form
        {
            Text = "Service relay address", Font = Font, BackColor = Color.White, ForeColor = Ink,
            FormBorderStyle = FormBorderStyle.FixedDialog, StartPosition = FormStartPosition.CenterParent,
            ShowInTaskbar = false, MinimizeBox = false, MaximizeBox = false, AutoSize = true,
            AutoSizeMode = AutoSizeMode.GrowAndShrink
        };
        var body = Stack(18);
        body.Dock = DockStyle.None;
        body.ColumnStyles.Clear();
        body.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
        var ips = new ComboBox
        {
            DropDownStyle = ComboBoxStyle.DropDownList, Width = 260, DropDownWidth = 390,
            AccessibleName = "Relay network address"
        };
        ips.Items.AddRange(candidates);
        ips.SelectedIndex = Math.Max(0, Array.IndexOf(candidates, directAddress));
        var tcp = new NumericUpDown
        {
            Minimum = 1024, Maximum = 65535, Value = externalPort, Width = 86,
            AccessibleName = "Relay external port"
        };
        var open = ActionButton("Show QR code", true);
        open.DialogResult = DialogResult.OK;
        var cancel = ActionButton("Cancel");
        cancel.DialogResult = DialogResult.Cancel;
        var note = Line("");
        void Check()
        {
            open.Enabled = tcp.Value != port.Value;
            note.Text = open.Enabled ? "Match the service’s listening address and external port." :
                "The external port must differ from the desktop port.";
            note.ForeColor = open.Enabled ? Muted : StopColor;
        }
        Check();
        tcp.ValueChanged += (_, _) => Check();
        body.Controls.Add(Line("Which address can your phone reach?", FontStyle.Bold, 12));
        body.Controls.Add(note);
        body.Controls.Add(Row(ips, Line("TCP"), tcp));
        body.Controls.Add(Row(open, cancel));
        picker.Controls.Add(body);
        picker.CancelButton = cancel;
        relayPicker = picker;
        try
        {
            if (picker.ShowDialog(this) != DialogResult.OK || !open.Enabled) return false;
            endpoint = ips.Text;
            externalPort = (int)tcp.Value;
            return true;
        }
        finally { relayPicker = null; }
    }

    private void BeginQrPairing()
    {
        if (!running || !qr.Enabled || qrWindow != null) return;
        int requested = epoch;
        bool opened = false, approved = false;
        // Keep the entire modal flow local, even during relay selection
        // or if the network pairing attempt fails before the dialog closes.
        host.LocalApproval = true;
        try
        {
            string endpoint = address.Text;
            int externalPort = (int)port.Value;
            if (relay.Checked && !ChooseRelayEndpoint(out endpoint, out externalPort)) return;
            if (!running || epoch != requested || !qr.Enabled) return;

            long until = Environment.TickCount64 + 90_000;
            // Existing phone sessions stay up. The host pauses desktop input
            // and preview before the QR invitation becomes visible.
            string payload = host.OpenQrPairing(endpoint, externalPort);
            opened = true;
            pairUntil = until;
            using var dialog = new QrWindow(host.PairingId, endpoint, externalPort, QrImage.Render(payload));
            qrWindow = dialog;
            ShowState();
            approved = dialog.ShowDialog(this) == DialogResult.OK && dialog.CanApprove &&
                running && !closing && epoch == requested && dialog.Ticket == host.PairingId &&
                Environment.TickCount64 < until;
            if (running && epoch == requested)
            {
                detail.Text = approved ? "Waiting for your phone to finish pairing…" :
                    Environment.TickCount64 >= until ? "QR code expired. Choose Pair with QR to retry." :
                    dialog.HasClaim ? "Pairing denied." : "QR pairing cancelled.";
            }
        }
        catch (Exception)
        {
            detail.Text = "Could not open QR pairing. Check your listening address or use Pair with PIN.";
        }
        finally
        {
            host.LocalApproval = false;
            if (opened)
            {
                QrWindow? completed = qrWindow;
                qrWindow = null;
                if (!approved) host.CancelQrPairing();
                // Resolve only after the modal has gone away. The host checks a final phone ACK.
                completed?.Resolve(approved);
                pairUntil = 0;
                qrAckFingerprint = approved ? completed?.ClaimedFingerprint : null;
                qrAckUntil = approved ? Environment.TickCount64 + 5_000 : 0;
                CountDown();
            }
        }
    }

    private Task<bool> AskQr(string name, string fingerprint, int ticket)
    {
        var answer = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
        if (!Post(() =>
        {
            if (!running || qrWindow == null || qrWindow.Ticket != ticket ||
                host.PairingId != ticket || pairUntil <= Environment.TickCount64 || qrWindow.HasClaim ||
                !qrWindow.Visible || fingerprint.Length < 12)
            {
                answer.TrySetResult(false);
                return;
            }
            qrWindow.Claim(DeviceName(name), fingerprint, answer);
        })) answer.TrySetResult(false);
        return answer.Task;
    }

    // One modal changes from a scannable invitation to a local approval request.
    // The QR bitmap is destroyed before the approval controls become available.
    private sealed class QrWindow : Form
    {
        private readonly Label heading = Centered("Pair this PC", 18, FontStyle.Bold);
        private readonly Label instruction = Centered("On your phone, open the top-right menu in Ultimate PC Remote and choose Scan PC QR code.", 11);
        private readonly Label endpoint = Centered("", 10, FontStyle.Regular, true);
        private readonly Label countdown = Centered("", 10, FontStyle.Bold);
        private readonly Panel canvas = new() { Dock = DockStyle.Fill, BackColor = Color.White, Margin = Padding.Empty };
        private readonly Button allow = ActionButton("Approve", true);
        private readonly Button cancel = ActionButton("Cancel");
        private readonly CheckBox verify = Option("The phone codes match");
        private Bitmap? code;
        private TaskCompletionSource<bool>? reply;
        public int Ticket { get; }
        public string? ClaimedFingerprint { get; private set; }
        public bool HasClaim => reply != null;
        public bool CanApprove => HasClaim && verify.Checked && allow.Enabled;

        public QrWindow(int ticket, string address, int port, Bitmap bitmap)
        {
            Ticket = ticket;
            code = bitmap;
            Text = "Pair with QR";
            StartPosition = FormStartPosition.CenterParent;
            FormBorderStyle = FormBorderStyle.FixedDialog;
            MaximizeBox = MinimizeBox = ShowInTaskbar = false;
            BackColor = Color.White;
            ForeColor = Ink;
            Font = new Font("Segoe UI", 10);
            AutoScaleDimensions = new SizeF(96, 96);
            AutoScaleMode = AutoScaleMode.Dpi;
            ClientSize = new Size(480, 620);
            AutoScroll = true;

            var body = new TableLayoutPanel
            {
                Dock = DockStyle.Fill, ColumnCount = 1, RowCount = 5, Padding = new Padding(18, 12, 18, 12),
                MinimumSize = new Size(360, 405)
            };
            body.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
            body.RowStyles.Add(new RowStyle(SizeType.Absolute, 44));
            body.RowStyles.Add(new RowStyle(SizeType.Absolute, 66));
            body.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
            body.RowStyles.Add(new RowStyle(SizeType.Absolute, 36));
            body.RowStyles.Add(new RowStyle(SizeType.AutoSize));
            instruction.ForeColor = Muted;
            endpoint.Text = $"{address}   ·   TCP {port}";
            endpoint.ForeColor = Muted;
            canvas.AccessibleName = "Single-use pairing QR code";
            canvas.Paint += PaintCode;
            canvas.Resize += (_, _) => canvas.Invalidate();
            var footer = new TableLayoutPanel { ColumnCount = 3, RowCount = 1, AutoSize = true, Dock = DockStyle.Fill };
            footer.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
            footer.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
            footer.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
            countdown.TextAlign = ContentAlignment.MiddleLeft;
            countdown.ForeColor = Teal;
            allow.Enabled = allow.Visible = false;
            allow.DialogResult = DialogResult.OK;
            cancel.DialogResult = DialogResult.Cancel;
            CancelButton = cancel;
            footer.Controls.Add(countdown, 0, 0);
            footer.Controls.Add(allow, 1, 0);
            footer.Controls.Add(cancel, 2, 0);
            body.Controls.Add(heading, 0, 0);
            body.Controls.Add(instruction, 0, 1);
            body.Controls.Add(canvas, 0, 2);
            body.Controls.Add(endpoint, 0, 3);
            body.Controls.Add(footer, 0, 4);
            Controls.Add(body);
        }

        protected override void OnLoad(EventArgs e)
        {
            base.OnLoad(e);
            var area = Screen.FromControl(Owner ?? this).WorkingArea;
            Width = Math.Min(Width, area.Width);
            Height = Math.Min(Height, area.Height);
            Left = Math.Clamp(Left, area.Left, area.Right - Width);
            Top = Math.Clamp(Top, area.Top, area.Bottom - Height);
        }

        private static Label Centered(string text, int size, FontStyle style = FontStyle.Regular, bool ellipsis = false) =>
            new()
            {
                Text = text, AutoSize = false, TextAlign = ContentAlignment.MiddleCenter,
                Dock = DockStyle.Fill, AutoEllipsis = ellipsis, Margin = Padding.Empty,
                UseMnemonic = false, Font = new Font("Segoe UI", size, style)
            };

        private void PaintCode(object? sender, PaintEventArgs e)
        {
            if (code == null) return;
            int side = Math.Min(canvas.ClientSize.Width, canvas.ClientSize.Height);
            int modules = code.Width / QrInvite.PixelsPerModule;
            if (side < modules) return;
            side = (side / modules) * modules;
            var bounds = new Rectangle((canvas.ClientSize.Width - side) / 2, (canvas.ClientSize.Height - side) / 2, side, side);
            e.Graphics.InterpolationMode = InterpolationMode.NearestNeighbor;
            e.Graphics.PixelOffsetMode = PixelOffsetMode.Half;
            e.Graphics.DrawImage(code, bounds, 0, 0, code.Width, code.Height, GraphicsUnit.Pixel);
        }

        public void Countdown(int seconds)
        {
            countdown.Text = $"Expires in {seconds / 60}:{seconds % 60:00}";
            if (seconds == 0) Close();
        }

        public void Claim(string device, string fingerprint, TaskCompletionSource<bool> decision)
        {
            ClaimedFingerprint = fingerprint;
            reply = decision;
            ClearImage();
            canvas.Refresh();
            heading.Text = "Allow remote control?";
            instruction.Text = "Compare the phone code below with the one in the Android app. Deny any unexpected request.";
            endpoint.Text = "Approval allows control of your unlocked desktop.";
            canvas.AccessibleName = "Phone confirmation";
            var approval = new TableLayoutPanel { Dock = DockStyle.Fill, ColumnCount = 1, RowCount = 3 };
            approval.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
            approval.RowStyles.Add(new RowStyle(SizeType.Percent, 32));
            approval.RowStyles.Add(new RowStyle(SizeType.Percent, 36));
            approval.RowStyles.Add(new RowStyle(SizeType.Percent, 32));
            var name = Centered(device, 13, FontStyle.Bold, true);
            name.TextAlign = ContentAlignment.BottomCenter;
            var proof = Centered(string.Join("-", fingerprint[..12].Chunk(4).Select(group => new string(group))), 18, FontStyle.Bold);
            proof.Font = new Font("Consolas", 19, FontStyle.Bold);
            proof.ForeColor = Teal;
            verify.Anchor = AnchorStyles.Top;
            verify.CheckedChanged += (_, _) => allow.Enabled = verify.Checked;
            approval.Controls.Add(name, 0, 0);
            approval.Controls.Add(proof, 0, 1);
            approval.Controls.Add(verify, 0, 2);
            canvas.Controls.Add(approval);
            cancel.Text = "Deny";
            allow.Visible = true;
            cancel.Focus();
        }

        public void Resolve(bool allowed) => reply?.TrySetResult(allowed);

        private void ClearImage()
        {
            code?.Dispose();
            code = null;
        }

        protected override void Dispose(bool disposing)
        {
            if (disposing) ClearImage();
            base.Dispose(disposing);
        }
    }
}
