using System.Drawing;
using System.Runtime.InteropServices;
using System.Windows.Forms;

namespace UltimateRemote;

internal sealed partial class MainWindow
{
    private readonly ComboBox monitors = new()
    {
        DropDownStyle=ComboBoxStyle.DropDownList, Width=345, DropDownWidth=550,
        AccessibleName="Display shared for drawing and absolute touch"
    };
    private readonly CheckBox gdiCompatibility=Option("GDI compatibility");
    private enum VideoMode { Jpeg, Hardware, Software }
    private readonly ComboBox videoEncoder=new()
    {
        DropDownStyle=ComboBoxStyle.DropDownList, Width=190, AccessibleName="Preview encoder"
    };
    private VideoMode Video => (VideoMode)videoEncoder.SelectedIndex;
    private readonly Button chooseFfmpeg=ActionButton("Choose ffmpeg.exe…");
    private string? ffmpegPath;
    private bool confirmExecutable;
    private string? ActiveFfmpeg => Video==VideoMode.Software && videoEncoder.Enabled && !confirmExecutable
        ? ffmpegPath : null;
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
        preview.CheckedChanged+=(_,_)=>UpdateSharing();
        videoEncoder.Items.AddRange(["JPEG (default)", "Hardware video", "FFmpeg (CPU)"]);
        videoEncoder.SelectedIndex=0;
        videoEncoder.SelectedIndexChanged+=(_,_)=>UpdateSharing();
        chooseFfmpeg.Click+=(_,_)=>{
            using var dialog=new OpenFileDialog {
                Title="Choose a trusted local FFmpeg executable", Filter="FFmpeg|ffmpeg.exe",
                CheckFileExists=true, RestoreDirectory=true
            };
            if(dialog.ShowDialog(this)!=DialogResult.OK) return;
            if(!FfmpegEncoder.IsLocalExecutable(dialog.FileName))
            {
                MessageBox.Show(this,"Choose ffmpeg.exe on a local fixed drive.","Preview encoder");
                return;
            }
            ffmpegPath=dialog.FileName;
            confirmExecutable=false;
            UpdateSharing();
            SaveConfig();
        };
        gdiCompatibility.CheckedChanged+=(_,_)=>UpdateSharing();
        RefreshDisplays();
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
        chooseFfmpeg.Visible=Video==VideoMode.Software;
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
        if(confirmExecutable) return "Administrator mode requires choosing ffmpeg.exe again for this session. Using JPEG until then.";
        if(string.IsNullOrEmpty(ActiveFfmpeg)) return "Choose a trusted local ffmpeg.exe with libx264 or libx265. Using JPEG until then.";
        string status=connected ? host.SoftwareStatus??"" : "";
        if(status.Length==0) status="Choose H.264 or HEVC on Android for CPU video up to 30 fps.";
        return $"{status}  {ActiveFfmpeg}";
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
