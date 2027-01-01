using System.Drawing;
using System.Runtime.InteropServices;
using UltimateRemote;

// These exercise only conversion, validation and structure layouts.
// No native API call or desktop permissions are needed.
int checks = 0;
void Check(bool ok, string description)
{
    if (!ok) throw new Exception(description);
    ++checks;
}
void Reject(Action invalid, string description)
{
    try { invalid(); } catch (InvalidDataException) { ++checks; return; }
    throw new Exception(description);
}

if (Environment.Is64BitProcess)
{
    Check(Marshal.SizeOf<Native.Input>() == 40, "INPUT ABI");
    Check(Marshal.OffsetOf<Native.Input>("Data") == 8, "INPUT union alignment");
    Check(Marshal.SizeOf<Native.PointerInfo>() == 96, "POINTER_INFO ABI");
    Check(Marshal.SizeOf<Native.TouchInfo>() == 144, "POINTER_TOUCH_INFO ABI");
    Check(Marshal.SizeOf<PrecisionPad.PointerTypeInfo>() == 152, "POINTER_TYPE_INFO ABI");
    Check(Marshal.SizeOf<PrecisionPad.Parameters>() == 40, "SYNTHETIC_DEVICE_CREATION_PARAMS ABI");
}

string message = "Käytävä • Çë • 中文 • 🧑‍💻 • A\u030A";
var keyEvents = DesktopInput.Unicode(message);
Check(keyEvents.Length == 2 * message.Length, "Unicode event count");
for (int i = 0; i < keyEvents.Length; ++i)
{
    var ev = keyEvents[i];
    var key = ev.Data.Keyboard;
    Check(ev.Type == 1 && key.VirtualKey == 0 && key.Scan == message[i / 2] &&
        key.Flags == (i % 2 == 0 ? 4u : 6u), "UTF-16 code unit or release mismatch");
}
Check(DesktopInput.VirtualKey(13, true).Data.Keyboard.Flags == 0, "Main Return");
Check(DesktopInput.VirtualKey(0x10D, true).Data.Keyboard.VirtualKey == 13, "Numpad Return key");
Check(DesktopInput.VirtualKey(0x10D, false).Data.Keyboard.Flags == 3, "Numpad Return release");
Check(DesktopInput.VirtualKey(0xA3, true).Data.Keyboard.Flags == 1, "Right Ctrl");
Check(DesktopInput.VirtualKey(0xA2, true).Data.Keyboard.Flags == 0, "Left Ctrl");
Check(DesktopInput.VirtualKey(0x25, true).Data.Keyboard.Flags == 1, "Left arrow");
Check(DesktopInput.VirtualKey(0x64, true).Data.Keyboard.Flags == 0, "Numpad 4");
foreach (int key in new[] { -1, 0, 0xE7, 0xFF, 0x11B })
    Reject(() => DesktopInput.VirtualKey(key, true), "Invalid virtual key");
Reject(() => DesktopInput.Unicode(new string('a', 16385)), "Oversized commit");
var monitor = new Size(3840, 2160);
var fit = Viewport.Plan(monitor, 0, 0, 1, 1, 1280, 1280);
Check(fit.Output == new Size(1280, 720), "Full desktop letterbox");
var zoom = Viewport.Plan(monitor, .5f, .25f, .25f, .25f, 1280, 1280);
Check(zoom.Source == new Rectangle(1920, 540, 960, 540), "Zoom crop");
Check(zoom.Source.Size == zoom.Output, "Native pixel zoom");
var edge = Viewport.Plan(monitor, .99999f, .99999f, .00001f, .00001f, 10, 10);
Check(edge.Source == new Rectangle(3839, 2159, 1, 1), "Subpixel edge crop");
Reject(() => Viewport.Plan(monitor, .5f, 0, 1, 1, 10, 10), "Off-screen crop");
Reject(() => Viewport.Plan(monitor, float.NaN, 0, 1, 1, 10, 10), "Nonfinite position");
Reject(() => Viewport.Plan(monitor, 0, 0, float.PositiveInfinity, 1, 10, 10), "Infinite extent");
Reject(() => Viewport.Plan(monitor, 0, 0, 1, 1, 0, 10), "Zero maximum width");
var secondary = new Rectangle(-2560,-130,2560,1440);
Check(DesktopInput.ToDesktop(secondary,0,0)==new Point(-2560,-130),"Secondary top-left");
Check(DesktopInput.ToDesktop(secondary,1,1)==new Point(-1,1309),"Secondary bottom-right");
Check(DesktopInput.ToDesktop(new Rectangle(1920,0,1280,720),1,0)==new Point(3199,0),"Right display");
Console.WriteLine($"{checks} desktop conversion and ABI checks passed.");
EncoderChecks.Run();
FfmpegChecks.Run();
FfmpegLocatorChecks.Run();
HintPreviewChecks.Run();
XboxChecks.Run();
