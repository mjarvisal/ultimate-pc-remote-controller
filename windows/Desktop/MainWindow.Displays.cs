using System.Drawing;
using System.Runtime.InteropServices;
using System.Windows.Forms;

namespace UltimateRemote;

internal sealed partial class MainWindow
{
    private readonly ComboBox monitors = new()
    {
        DropDownStyle=ComboBoxStyle.DropDownList, Width=345, DropDownWidth=550,
        AccessibleName="Display shared for screen preview"
    };
    private readonly CheckBox gdiCompatibility=Option("GDI compatibility");
    private enum VideoMode { Jpeg, Hardware, Software }
    private readonly ComboBox videoEncoder=new()
    {
        DropDownStyle=ComboBoxStyle.DropDownList, Width=190, AccessibleName="Preview encoder"
    };
    private VideoMode Video => (VideoMode)videoEncoder.SelectedIndex;
    private readonly Button chooseFfmpeg=ActionButton("Choose ffmpeg.exe…");
    private readonly Button detectFfmpeg=ActionButton("Auto-detect");
    // Only an explicit override is saved. WinGet can move the target on every upgrade.
    private string? manualFfmpeg, approvedFfmpeg;
    private FfmpegLocation? ffmpeg;
    private bool elevatedHost, searching;
    private int searchRevision;
    private bool SoftwareEnabled => Video==VideoMode.Software && preview.Checked && !gdiCompatibility.Checked;
    private string? ActiveFfmpeg => SoftwareEnabled ? ffmpeg?.ForLaunch(elevatedHost,approvedFfmpeg) : null;
    private readonly Label shareInfo=Line("Input only. No display is captured.");
    private readonly System.Windows.Forms.Timer topologyTimer=new() { Interval=320 };
    private bool populating;
    private string selectedMonitor="";

    // Match the monitor interface, since Windows can reuse DISPLAYn after a hotplug.
    [StructLayout(LayoutKind.Sequential, CharSet=CharSet.Unicode)]
    private struct MonitorDevice
    {
        public int Size;
        [MarshalAs(UnmanagedType.ByValTStr,SizeConst=32)] public string Name;
        [MarshalAs(UnmanagedType.ByValTStr,SizeConst=128)] public string Description;
        public int Flags;
        [MarshalAs(UnmanagedType.ByValTStr,SizeConst=128)] public string Id;
        [MarshalAs(UnmanagedType.ByValTStr,SizeConst=128)] public string Key;
    }
    [DllImport("user32.dll",CharSet=CharSet.Unicode,EntryPoint="EnumDisplayDevicesW",ExactSpelling=true)]
    private static extern bool DisplayDevice(string adapter,uint index,ref MonitorDevice device,uint flags);

    private sealed record Choice(string Key,string Name,Rectangle Bounds)
    {
        public override string ToString()=>Name;
    }
    private void InitDisplays()
    {
        shareInfo.MaximumSize=new(745,0);
        shareInfo.ForeColor=Muted;
        topologyTimer.Tick+=(_,_)=>{topologyTimer.Stop(); RefreshDisplays();};
        monitors.SelectedIndexChanged+=(_,_)=>{
            if(populating || monitors.SelectedItem is not Choice target) return;
            selectedMonitor=target.Key;
            UpdateSharing();
        };
        preview.CheckedChanged+=(_,_)=>RefreshEncoder();
        videoEncoder.Items.AddRange(["JPEG (default)", "Hardware video", "FFmpeg (CPU)"]);
        videoEncoder.SelectedIndex=0;
        videoEncoder.SelectedIndexChanged+=(_,_)=>RefreshEncoder();
        detectFfmpeg.Click+=(_,_)=>{
            manualFfmpeg=approvedFfmpeg=null;
            RefreshEncoder();
            SaveConfig();
        };
        chooseFfmpeg.Click+=(_,_)=>{
            using var dialog=new OpenFileDialog {
                Title="Choose a trusted local FFmpeg executable", Filter="FFmpeg|ffmpeg.exe",
                FileName=ffmpeg?.Path??"ffmpeg.exe", CheckFileExists=true, RestoreDirectory=true
            };
            if(dialog.ShowDialog(this)!=DialogResult.OK) return;
            if(FfmpegLocator.Selected(dialog.FileName) is not { } choice)
            {
                MessageBox.Show(this,"Choose a Windows ffmpeg.exe on a local fixed drive.","Preview encoder");
                return;
            }
            searchRevision++;
            searching=false;
            manualFfmpeg=dialog.FileName;
            approvedFfmpeg=choice.Path;
            ffmpeg=choice;
            UpdateSharing();
            SaveConfig();
        };
        gdiCompatibility.CheckedChanged+=(_,_)=>RefreshEncoder();
        RefreshDisplays();
    }

    private async void RefreshEncoder()
    {
        int revision=++searchRevision;
        searching=SoftwareEnabled && !initializing;
        ffmpeg=null;
        UpdateSharing();
        if(!searching) return;

        string? saved=manualFfmpeg;
        FfmpegLocation? result;
        try { result=await Task.Run(()=>FfmpegLocator.Find(saved)); }
        catch (Exception) { result=null; } // Discovery is optional. Leave JPEG available.
        // A manual selection, mode change or shutdown supersedes the pending search.
        if(closing || revision!=searchRevision) return;
        searching=false;
        ffmpeg=result;
        if(!topologyTimer.Enabled && ActiveFfmpeg!=null) UpdateSharing();
        else
        {
            detectFfmpeg.Enabled=SoftwareEnabled;
            RefreshShareInfo();
        }
    }

    private void RefreshDisplays()
    {
        if (closing) return;
        populating=true;
        try
        {
            monitors.Items.Clear();
            var screens=Screen.AllScreens;
            var primary=screens.FirstOrDefault(s=>s.Primary);
            monitors.Items.Add(new Choice("", "Follow the Windows primary display",primary?.Bounds??Rectangle.Empty));
            foreach(var screen in screens)
            {
                var md=new MonitorDevice{Size=Marshal.SizeOf<MonitorDevice>()};
                bool id=DisplayDevice(screen.DeviceName,0,ref md,1) && !string.IsNullOrEmpty(md.Id);
                var b=screen.Bounds;
                string label=$"{screen.DeviceName.Split('\\').Last()}   {b.Width} × {b.Height}   {(id?md.Description:"")}";
                monitors.Items.Add(new Choice(id?md.Id:screen.DeviceName,label,b));
            }
            var choice=monitors.Items.Cast<Choice>().FirstOrDefault(c=>c.Key==selectedMonitor);
            if(choice==null)
            {
                choice=new Choice(selectedMonitor,"Selected display missing · sharing paused",Rectangle.Empty);
                monitors.Items.Add(choice);
            }
            monitors.SelectedItem=choice;
        }
        catch(Exception) { monitors.Items.Clear(); }
        finally { populating=false; }
        UpdateSharing();
    }
    private void UpdateSharing()
    {
        bool enabled=preview.Checked;
        monitors.Enabled=enabled;
        gdiCompatibility.Enabled=enabled;
        videoEncoder.Enabled=enabled && !gdiCompatibility.Checked;
        detectFfmpeg.Visible=chooseFfmpeg.Visible=Video==VideoMode.Software;
        detectFfmpeg.Enabled=videoEncoder.Enabled && !searching;
        chooseFfmpeg.Enabled=videoEncoder.Enabled;
        Rectangle bounds=enabled && monitors.SelectedItem is Choice choice ? choice.Bounds : Rectangle.Empty;
        if(!enabled) host.AllowPreview=false;
        host.SetDisplay(bounds, videoEncoder.Enabled && Video==VideoMode.Hardware, running,
            selectedMonitor, gdiCompatibility.Checked, ActiveFfmpeg);
        host.AllowPreview=enabled;
        RefreshShareInfo();
    }

    private void RefreshShareInfo()
    {
        if(topologyTimer.Enabled) return;
        shareInfo.Text=!preview.Checked ? "Input only. No display is captured." :
            monitors.SelectedItem is not Choice target || target.Bounds.IsEmpty ? "Sharing paused until the chosen display is available. Input stays connected." :
            gdiCompatibility.Checked ? "GDI only · JPEG up to 15 fps. Test this if a capture outline appears in Moonlight." :
            Video==VideoMode.Software ? SoftwareInfo() :
            Video==VideoMode.Hardware ? "Hardware video may share an encoder with Sunshine or Apollo. JPEG is the fallback." :
            "Drawing preview uses JPEG and leaves the hardware video encoder free for Sunshine or Apollo.";
    }
    private string SoftwareInfo()
    {
        if(searching) return "Looking for FFmpeg on this PC…";
        if(ffmpeg==null) return "FFmpeg not found. Using JPEG. Install FFmpeg and click Auto-detect, or choose ffmpeg.exe.";
        string label=ffmpeg.Manual ? "Manual" : $"Detected via {ffmpeg.Source}";
        if(manualFfmpeg!=null && !ffmpeg.Manual) label="Saved file unavailable. "+label;
        string status=connected ? host.SoftwareStatus??"" : "";
        if(ActiveFfmpeg==null) status="Administrator mode requires confirmation. Review the path with Choose ffmpeg.exe. Using JPEG until then.";
        else if(status.Length==0) status="Choose H.264 or HEVC on Android for CPU video up to 30 fps.";
        return $"{label} · {ffmpeg.Path}\r\n{status}";
    }

    private void DisplayChanged(object? sender,EventArgs e) => Post(()=>
    {
        // Immediately retire old coordinates. Enumerate once the display event burst settles.
        if (!topologyTimer.Enabled) host.SetDisplay(Rectangle.Empty,false);
        if(preview.Checked) shareInfo.Text="Updating the shared display. Input stays connected.";
        topologyTimer.Stop();
        topologyTimer.Start();
    });
}
