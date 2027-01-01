using System.Drawing;
using System.Windows.Forms;

namespace UltimateRemote;

internal sealed partial class MainWindow
{
    private readonly ListView peers = new()
    {
        View = View.Details, FullRowSelect = true, MultiSelect = false, HideSelection = false,
        HeaderStyle = ColumnHeaderStyle.Nonclickable, Dock = DockStyle.Fill, Height = 145,
        ShowItemToolTips = true, BorderStyle = BorderStyle.FixedSingle, AccessibleName = "Paired devices"
    };
    private readonly NumericUpDown priority = new()
    {
        Minimum = 0, Maximum = 100, Width = 72, AccessibleName = "Desktop priority from 0 to 100"
    };
    private readonly Button applyPriority = ActionButton("Apply priority", true);
    private readonly Button revoke = ActionButton("Revoke");
    private readonly Label selectedKey = Line("", FontStyle.Regular, 9);
    private bool updatingPeers;
    private Peer? SelectedPeer => peers.SelectedItems.Count == 1 ? peers.SelectedItems[0].Tag as Peer : null;

    private void AddPeerControls(TableLayoutPanel body)
    {
        body.Controls.Add(Heading("Paired devices"));
        body.Controls.Add(Line("Highest priority controls the desktop. At equal priority the first phone to connect wins."));
        peers.Columns.Add("Phone", 164);
        peers.Columns.Add("Priority", 72);
        peers.Columns.Add("Desktop", 100);
        peers.Columns.Add("Connection", 135);
        peers.Columns.Add("Gamepad", 326);
        body.Controls.Add(peers);
        body.RowStyles.Clear();
        for (int i = 0; i < body.Controls.Count - 1; i++) body.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        body.RowStyles.Add(new RowStyle(SizeType.Absolute, 145));
        selectedKey.ForeColor = Muted;
        selectedKey.MaximumSize = new Size(810, 0);
        body.Controls.Add(selectedKey);
        body.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        body.Controls.Add(Row(Line("Desktop priority (0–100)"), priority, applyPriority, revoke));
        body.RowStyles.Add(new RowStyle(SizeType.AutoSize));

        peers.SelectedIndexChanged += (_, _) => { if (!updatingPeers) LoadSelection(); };
        applyPriority.Click += (_, _) => ChangePeer(remove: false);
        revoke.Click += (_, _) => ChangePeer(remove: true);
    }

    private void LoadSelection()
    {
        Peer? peer = SelectedPeer;
        priority.Value = peer?.Priority ?? 0;
        selectedKey.Text = peer == null ? "Select a phone to see its fingerprint, edit its priority or revoke access."
            : $"SHA-256   {peer.Fingerprint}";
        EnablePeerEditor();
    }

    private void EnablePeerEditor()
    {
        bool enabled = SelectedPeer != null && !updatingPeers && pairUntil == 0 && qrAckUntil == 0;
        priority.Enabled = applyPriority.Enabled = revoke.Enabled = enabled;
    }

    // Preserve selection and any unsaved edit while another phone connects
    // or a controller reports a change. Only Apply writes to the database.
    private void ReloadPeers()
    {
        var known = host.Peers;
        Peer? previous = SelectedPeer;
        updatingPeers = true;
        peers.BeginUpdate();
        try
        {
            foreach (ListViewItem row in peers.Items.Cast<ListViewItem>().ToArray())
                if (!known.Any(p => p.Fingerprint == row.Name)) peers.Items.Remove(row);
            foreach (var peer in known)
            {
                var item = peers.Items[peer.Fingerprint];
                if (item == null)
                {
                    item = new ListViewItem(new[] { "", "", "", "", "" }) { Name = peer.Fingerprint };
                    peers.Items.Add(item);
                }
                if (item.Tag as Peer == peer) continue;
                item.Tag = peer;
                item.Text = DeviceName(peer.Name);
                item.SubItems[1].Text = peer.Priority.ToString();
            }
        }
        finally
        {
            peers.EndUpdate();
            updatingPeers = false;
        }
        if (previous == null || previous != SelectedPeer) LoadSelection();
    }

    private void RefreshClientState(IReadOnlyList<ClientInfo> clients)
    {
        bool paused = clients.Count > 0 && !clients.Any(c => c.DesktopOwner);
        foreach (ListViewItem item in peers.Items)
        {
            var client = clients.FirstOrDefault(c => c.Fingerprint == item.Name);
            string role = client == null ? "—" : paused ? "Paused" : client.DesktopOwner ? "Owner" : "Standby";
            string paths = client?.Paths ?? "Offline";
            string pad = client?.GamepadStatus ?? "—";
            if (item.SubItems[2].Text == role && item.SubItems[3].Text == paths && item.SubItems[4].Text == pad)
                continue;
            item.SubItems[2].Text = role;
            item.SubItems[3].Text = paths;
            item.SubItems[4].Text = pad;
            item.ForeColor = client == null ? Muted : client.DesktopOwner ? Teal : Ink;
            item.ToolTipText = $"{item.Text}   ·   {paths}\nGamepad   {pad}\nSHA-256   {item.Name}";
        }
        EnablePeerEditor();
    }

    private void ChangePeer(bool remove)
    {
        if (updatingPeers || SelectedPeer is not { } peer || !priority.Enabled) return;
        int value = (int)priority.Value;
        if (!remove && peer.Priority == value) return;
        string title = remove ? "Revoke device" : "Change desktop priority";
        string text = remove ? $"Revoke access for {DeviceName(peer.Name)}? This disconnects just this phone."
            : $"Set desktop priority for {DeviceName(peer.Name)} to {value}? This can transfer desktop control immediately.";
        int requested = epoch;
        host.LocalApproval = true;
        try
        {
            if (MessageBox.Show(this, $"{text}\n\nSHA-256\n{peer.Fingerprint}", title,
                MessageBoxButtons.YesNo, MessageBoxIcon.Warning, MessageBoxDefaultButton.Button2) != DialogResult.Yes ||
                closing || requested != epoch || SelectedPeer != peer) return;
            if (remove) host.Revoke(peer.Fingerprint);
            else host.SetPriority(peer.Fingerprint, value);
            ReloadPeers();
            detail.Text = remove ? "Device revoked." : "Desktop priority saved.";
        }
        catch (Exception ex) { detail.Text = ex.Message; }
        finally
        {
            host.LocalApproval = false;
            if (!closing) CountDown();
        }
    }
}
