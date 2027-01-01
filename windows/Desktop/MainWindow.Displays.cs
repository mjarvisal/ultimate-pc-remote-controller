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
    private readonly CheckBox allowEncoder=Option("Allow hardware video");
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
        allowEncoder.CheckedChanged+=(_,_)=>UpdateSharing();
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
        allowEncoder.Enabled=enabled && !gdiCompatibility.Checked;
        Rectangle bounds=enabled && monitors.SelectedItem is Choice choice ? choice.Bounds : Rectangle.Empty;
        if(!enabled) host.AllowPreview=false;
        host.SetDisplay(bounds, allowEncoder.Enabled && allowEncoder.Checked, running,
            selectedMonitor, gdiCompatibility.Checked);
        host.AllowPreview=enabled;
        shareInfo.Text=!enabled ? "Input only. No display is captured." :
            bounds.IsEmpty ? "Sharing paused until the chosen display is available. Input stays connected." :
            gdiCompatibility.Checked ? "GDI only · JPEG up to 15 fps. Test this if a capture outline appears in Moonlight." :
            allowEncoder.Checked ? "Hardware video may share an encoder with Sunshine or Apollo. JPEG is the fallback." :
            "Drawing preview uses JPEG and leaves the hardware video encoder free for Sunshine or Apollo.";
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
