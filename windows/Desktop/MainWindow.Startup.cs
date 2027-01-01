using Microsoft.Win32;
using System.Text.Json;
using System.Windows.Forms;

namespace UltimateRemote;

internal sealed record Startup(bool Hidden=false,bool Restore=true,bool Recover=true,bool Admin=false,
    bool Listen=false,string Address="",int Port=47381,int RelayPort=47382,bool Relay=false,
    bool Bluetooth=false,bool Hints=false,int Gamepad=0,bool Preview=false,string Monitor="",bool Gdi=false,bool Encoder=false,
    bool Software=false,string? FfmpegPath=null)
{
    internal const string Key=@"HKEY_CURRENT_USER\Software\PulzarGames\UltimateRemote";
    internal static Startup Load(){
        try{return JsonSerializer.Deserialize<Startup>(Registry.GetValue(Key,"Preferences","{}") as string ?? "{}")??new();}
        catch(Exception){return new();}
    }
}

internal sealed partial class MainWindow
{
    private readonly CheckBox login=Option("Start with Windows"), hidden=Option("Start minimized to tray"),
        restore=Option("Restore previous configuration"), recover=Option("Restart after a crash"),
        admin=Option("Run as administrator (UAC)");
    private readonly NotifyIcon tray=new();
    private readonly System.Windows.Forms.Timer retry=new(){Interval=3000};
    private string? pendingAddress;
    private int retries;
    private bool wantListening, exitRequested, watching, initializing=true;
    private const string RunKey=@"Software\Microsoft\Windows\CurrentVersion\Run";
    private const string Entry="UltimateRemote";
    private void SaveConfig(){
        if(initializing || closing)return;
        var cfg=new Startup(hidden.Checked,restore.Checked,recover.Checked,admin.Checked,
            wantListening, pendingAddress??(relay.Checked?directAddress:address.Text)??"",
            (int)(relay.Checked?directPort:port.Value),(int)(relay.Checked?port.Value:relayPort),
            relay.Checked,bluetooth.Checked,autoKeys.Checked,gamepad.SelectedIndex,
            preview.Checked,selectedMonitor,gdiCompatibility.Checked,Video==VideoMode.Hardware,
            Video==VideoMode.Software,manualFfmpeg);
        try{Registry.SetValue(Startup.Key,"Preferences",JsonSerializer.Serialize(cfg));}
        catch(Exception ex){detail.Text="Settings could not be saved. "+ex.Message;}
    }
    private void Reveal(){
        Show(); WindowState=FormWindowState.Normal; Activate();
    }
    private void Watch(){
        if(watching || !recover.Checked)return;
        try{
            using var monitor=System.Diagnostics.Process.Start(Environment.ProcessPath!,"--watch "+Environment.ProcessId);
            watching=monitor!=null;
        }catch(Exception ex){detail.Text="Recovery unavailable. "+ex.Message;}
    }
    internal void SetupStartup(Startup c,bool elevated,bool recovery){
        if(elevated)Text+=" · Administrator";
        hidden.Checked=c.Hidden; restore.Checked=c.Restore; recover.Checked=c.Recover; admin.Checked=c.Admin;
        string command="\""+Application.ExecutablePath+"\" --login";
        using(var run=Registry.CurrentUser.OpenSubKey(RunKey))
            login.Checked=string.Equals(run?.GetValue(Entry) as string,command,StringComparison.OrdinalIgnoreCase);
        var menu=new ContextMenuStrip();
        menu.Items.Add("Open Ultimate Remote",null,(_,_)=>Reveal());
        var devices=new ToolStripMenuItem("Connected devices");
        menu.Items.Add(devices);
        var startup=new ToolStripMenuItem("Start with Windows"){Checked=login.Checked};
        menu.Items.Add(startup);
        startup.Click+=(_,_)=>login.Checked=!login.Checked;
        menu.Opening+=(_,_)=>{
            devices.DropDownItems.Clear();
            foreach(var client in host.Clients){
                var peer=host.Peers.FirstOrDefault(p=>p.Fingerprint==client.Fingerprint);
                devices.DropDownItems.Add(DeviceName(peer?.Name??"Phone")+(client.DesktopOwner?" · controlling":""));
            }
            if(devices.DropDownItems.Count==0)devices.DropDownItems.Add("No connected phones").Enabled=false;
        };
        menu.Items.Add("Restart server",null,(_,_)=>{
            pendingAddress=null; Stop("Restarting"); Start(); SaveConfig();
            if(!running)Reveal();
        });
        menu.Items.Add("Exit",null,(_,_)=>{exitRequested=true;Close();});
        tray.Icon=Icon;tray.Text=Text;tray.ContextMenuStrip=menu;tray.Visible=true;
        tray.DoubleClick+=(_,_)=>Reveal();
        login.CheckedChanged+=(_,_)=>{
            if(login.Checked==startup.Checked)return;
            try{
                using var run=Registry.CurrentUser.CreateSubKey(RunKey);
                if(login.Checked)run.SetValue(Entry,command);else run.DeleteValue(Entry,false);
                startup.Checked=login.Checked;
                SaveConfig();
            }catch(Exception ex){login.Checked=startup.Checked;MessageBox.Show(ex.Message);}
        };
        admin.CheckedChanged+=(_,_)=>{
            if(admin.Checked && MessageBox.Show(this,"Paired controllers will be able to operate elevated programs. Allow administrator mode on next launch?",
                "Administrator mode",MessageBoxButtons.YesNo,MessageBoxIcon.Warning,MessageBoxDefaultButton.Button2)!=DialogResult.Yes)
                admin.Checked=false;
            SaveConfig();
        };
        recover.CheckedChanged+=(_,_)=>{SaveConfig();Watch();};
        // Never start an elevated child from an executable path in user-writable preferences.
        elevatedHost=elevated;
        if(c.Restore){
            wantListening=c.Listen;
            if(address.Items.Contains(c.Address))address.SelectedItem=c.Address;
            port.Value=Math.Clamp(c.Port,1024,65535);
            relayPort=Math.Clamp(c.RelayPort,1024,65535);
            relay.Checked=c.Relay;
            bluetooth.Checked=c.Bluetooth; autoKeys.Checked=c.Hints;
            gamepad.SelectedIndex=Math.Clamp(c.Gamepad,0,2);
            selectedMonitor=c.Monitor; RefreshDisplays();
            manualFfmpeg=c.FfmpegPath;
            gdiCompatibility.Checked=c.Gdi;
            videoEncoder.SelectedIndex=(int)(c.Software ? VideoMode.Software : c.Encoder ? VideoMode.Hardware : VideoMode.Jpeg);
            preview.Checked=c.Preview;
            if(c.Listen && !c.Relay && !address.Items.Contains(c.Address))pendingAddress=c.Address;
        }
        foreach(var box in new[]{hidden,restore,bluetooth,autoKeys,preview,gdiCompatibility,relay})
            box.CheckedChanged+=(_,_)=>SaveConfig();
        videoEncoder.SelectedIndexChanged+=(_,_)=>SaveConfig();
        gamepad.SelectedIndexChanged+=(_,_)=>SaveConfig();
        monitors.SelectedIndexChanged+=(_,_)=>{if(!populating)SaveConfig();};
        port.ValueChanged+=(_,_)=>SaveConfig();
        address.SelectionChangeCommitted+=(_,_)=>{pendingAddress=null;SaveConfig();};
        retry.Tick+=(_,_)=>{
            if(pendingAddress==null){retry.Stop();return;}
            RefreshAddresses();
            if(address.Items.Contains(pendingAddress)){
                address.SelectedItem=pendingAddress;pendingAddress=null;retry.Stop();Start();
                if(!running)Reveal();
            }else if(++retries>=20){retry.Stop();Reveal();detail.Text="Saved address unavailable. Select an interface to start.";}
        };
        Shown+=(_,_)=>{
            initializing=false;
            if(SoftwareEnabled) RefreshEncoder();
            if(!recovery)Watch();
            else {
                var rearm=new System.Windows.Forms.Timer{Interval=60000};
                rearm.Tick+=(_,_)=>{rearm.Dispose();if(!closing)Watch();};
                FormClosed+=(_,_)=>rearm.Dispose();
                rearm.Start();
            }
            if(pendingAddress!=null){detail.Text="Waiting for "+pendingAddress;retry.Start();}
            else if(c.Restore && c.Listen)Start();
            SaveConfig();
            if(c.Hidden && !recovery && (running || !c.Listen || pendingAddress!=null))Hide();
            else WindowState=FormWindowState.Normal;
        };
        if(c.Hidden && !recovery)WindowState=FormWindowState.Minimized;
        Resize+=(_,_)=>{if(!initializing && WindowState==FormWindowState.Minimized)Hide();};
    }
    protected override void OnFormClosing(FormClosingEventArgs e){
        if(!exitRequested && e.CloseReason==CloseReason.UserClosing){
            e.Cancel=true;Hide();return;
        }
        base.OnFormClosing(e);
    }
}
