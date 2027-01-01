using System;
using System.ComponentModel;
using System.Drawing;
using System.IO;
using System.Runtime.InteropServices;
using System.Threading;

namespace UltimateRemote;

// PT_TOUCHPAD is separate from absolute touchscreen input. The system handles
// cursor acceleration and gestures using a nominal 100 x 60 mm touch surface.
// See https://learn.microsoft.com/windows/win32/input-precisiontouchpad/precision-touchpad-guide
internal sealed class PrecisionPad(DesktopInput desktop) : IDisposable
{
    private const int Width = 10000, Height = 6000; // 0.01 mm units
    private const uint Confidence = 0x4000, InRange = 2, InContact = 4;
    private const uint Touchpad = 5, NoFeedback = 3, PhysicalSize = 1;
    private readonly Point[] points = new Point[5];
    private readonly bool[] active = new bool[5];
    private readonly PointerTypeInfo[] contacts = new PointerTypeInfo[5];
    private nint device;
    private bool fallback, notified, canTap;
    private int count, peak;
    private long started, stamp;
    private double restX, restY;

    [StructLayout(LayoutKind.Sequential)]
    internal struct Parameters
    {
        internal uint Type, Count, Feedback;
        internal nint Monitor;
        internal uint Width, Height, Options;
    }

    // The touch member is the largest of the POINTER_TYPE_INFO union members.
    [StructLayout(LayoutKind.Sequential)]
    internal struct PointerTypeInfo
    {
        internal uint Type;
        internal Native.TouchInfo Touch;
    }

    [DllImport("user32.dll", ExactSpelling = true, SetLastError = true)]
    private static extern nint CreateSyntheticPointerDevice2(in Parameters parameters);

    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool InjectSyntheticPointerInput(nint device, [In] PointerTypeInfo[] contacts, uint count);

    [DllImport("user32.dll")]
    private static extern void DestroySyntheticPointerDevice(nint device);

    internal event Action? UsingFallback;

    private void Open()
    {
        if (device != 0 || fallback) return;
        var settings = new Parameters
        {
            Type = Touchpad, Count = 5, Feedback = NoFeedback,
            Width = Width, Height = Height, Options = PhysicalSize
        };
        try { device = CreateSyntheticPointerDevice2(in settings); }
        catch (EntryPointNotFoundException) { }
        fallback = device == 0;
    }

    internal void Update(int id, int phase, float x, float y, float pressure)
    {
        if (id is < 0 or >= 5 || phase is < 0 or > 3 ||
            !(x is >= 0 and <= 1 && y is >= 0 and <= 1 && pressure is >= 0 and <= 1))
            throw new InvalidDataException("Invalid touchpad sample.");
        if (phase == 3) { Reset(); return; }
        if (!active[id] && phase != 0) return;
        if (active[id] && phase == 0) throw new InvalidDataException("Contact already active.");
        Native.RequireDesktop();
        Open();
        var next = new Point((int)Math.Round(x * (Width - 1)), (int)Math.Round(y * (Height - 1)));
        Point previous = points[id];
        points[id] = next;
        if (phase == 0)
        {
            if (count == 0)
            {
                started = Environment.TickCount64;
                canTap = true;
                peak = 0;
            }
            peak = Math.Max(peak, ++count);
            restX = restY = 0;
            active[id] = true;
        }

        if (!fallback && !SubmitFrame(phase == 2 ? id : -1))
        {
            // Some builds export the entry point but reject the device or input.
            // Never replay a partial gesture as a click after switching backends.
            DestroySyntheticPointerDevice(device);
            device = 0;
            canTap = false;
            fallback = true;
        }
        if (fallback)
        {
            if (!notified) { notified = true; UsingFallback?.Invoke(); }
            if (phase == 1) MouseFallback(next.X - previous.X, next.Y - previous.Y);
            if (phase == 2 && count == 1 && peak <= 2 && canTap && Environment.TickCount64 - started < 250)
            {
                desktop.Button(peak, true);
                desktop.Button(peak, false);
            }
        }
        if (phase == 2)
        {
            active[id] = false;
            count--;
            restX = restY = 0;
        }
    }

    private bool SubmitFrame(int released)
    {
        int n = 0;
        stamp = Math.Max(stamp + 1, Environment.TickCount64 - started + 1);
        for (int i = 0; i < active.Length; ++i)
        {
            if (!active[i]) continue;
            contacts[n++] = new PointerTypeInfo
            {
                Type = Touchpad,
                Touch = new Native.TouchInfo
                {
                    Pointer = new Native.PointerInfo
                    {
                        Id = (uint)i, Himetric = points[i], Time = unchecked((uint)stamp),
                        Flags = i == released ? Confidence : Confidence | InRange | InContact
                    }
                }
            };
        }
        if (InjectSyntheticPointerInput(device, contacts, (uint)n)) return true;
        if (Marshal.GetLastWin32Error() != 21) return false;
        Thread.Sleep(1);
        return InjectSyntheticPointerInput(device, contacts, (uint)n);
    }

    private void MouseFallback(int dx, int dy)
    {
        // Use the centroid for scrolling. Each incoming packet moves one point.
        if (count > 2 || count < peak) return;
        restX += dx * (count == 1 ? 0.14 : 0.10);
        restY += dy * (count == 1 ? 0.14 : 0.10);
        int x = (int)restX, y = (int)restY;
        if (x == 0 && y == 0) return;
        canTap = false;
        restX -= x;
        restY -= y;
        if (count == 1) desktop.Move(x, y);
        else desktop.Wheel(-x, y);
    }

    internal void Reset()
    {
        Array.Clear(active);
        canTap = notified = false;
        count = peak = 0;
        stamp = 0;
        if (device != 0)
        {
            // Destroy the device instead of synthesizing a tap during disconnect.
            DestroySyntheticPointerDevice(device);
            device = 0;
        }
    }

    public void Dispose() => Reset();
}
