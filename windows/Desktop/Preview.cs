using System;
using System.ComponentModel;
using System.Drawing;
using System.Drawing.Imaging;
using System.IO;
using System.Runtime.InteropServices;
using System.Security;

namespace UltimateRemote;

// Serialized by the preview worker. Input, authentication and disconnects
// never wait for the GPU or a frame. Both paths use physical desktop pixels.
internal sealed class DisplayGrabber(bool gdiOnly) : IDisposable
{
    private WgcCapture? capture;
    private nint lastMonitor;
    private Rectangle lastBounds;
    private long nextGdi;
    private long retryAt;
    private bool disposed;

    internal string ExpectedMonitorKey { get; set; } = "";
    internal int PreferredFps { get; set; } = 15;
    internal string Backend { get; private set; } = "Idle";

    internal Bitmap? Grab(Rectangle monitorBounds, Rectangle source, Size output)
    {
        ObjectDisposedException.ThrowIf(disposed, this);
        Native.RequireDesktop();
        if (monitorBounds.Width <= 0 || monitorBounds.Height <= 0 ||
            source.Width <= 0 || source.Height <= 0 || source.X < 0 || source.Y < 0 ||
            source.X > monitorBounds.Width - source.Width || source.Y > monitorBounds.Height - source.Height ||
            output.Width is <= 0 or > 2048 || output.Height is <= 0 or > 2048)
            throw new InvalidDataException("Invalid capture region.");

        nint monitor = RequireMonitor(monitorBounds);
        // The worker replaces the grabber for each new display revision.
        // Never follow a different monitor in the middle of a revision.
        if (lastMonitor != 0 && (monitor != lastMonitor || monitorBounds != lastBounds))
            throw new InvalidDataException("Display changed during capture.");
        lastMonitor = monitor;
        lastBounds = monitorBounds;

        Bitmap? frame = null;
        if (!gdiOnly && Environment.TickCount64 >= retryAt)
        {
            try
            {
                capture ??= new WgcCapture(monitor, monitorBounds.Size, PreferredFps);
                frame = capture.Read(source, output, PreferredFps);
            }
            catch (Exception ex) when (ex is not (UnauthorizedAccessException or SecurityException or
                InvalidDataException or OutOfMemoryException) && capture?.Closed != true)
            {
                // Older drivers, unsupported adapters and device removal can
                // invalidate a capture session. Retry away from the input path.
                ResetCapture();
                retryAt = Environment.TickCount64 + 10_000;
            }
        }

        if (frame == null)
        {
            // A static screen may not produce a new WGC frame. GDI provides
            // a fresh snapshot while waiting for a changed frame or a retry.
            if (Environment.TickCount64 < nextGdi) return null;
            Native.RequireDesktop();
            if (capture?.Closed == true || RequireMonitor(monitorBounds) != monitor)
                throw new InvalidDataException("Display changed before fallback.");
            // Bound the cost of GDI if the requested hardware stream has a high frame rate.
            nextGdi = Environment.TickCount64 + 67; // round up for a hard 15 fps ceiling
            source.Offset(monitorBounds.Location);
            frame = GdiCapture(source, output);
            Backend = "GDI";
        }
        else Backend = "Windows Graphics Capture";

        try
        {
            Native.RequireDesktop();
            if (capture?.Closed == true || RequireMonitor(monitorBounds) != monitor)
                throw new InvalidDataException("Display changed during capture.");
            return frame;
        }
        catch { frame.Dispose(); throw; }
    }

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private unsafe struct MonitorInfo
    {
        public int Size, Left, Top, Right, Bottom, WorkLeft, WorkTop, WorkRight, WorkBottom, Flags;
        public fixed char Device[32];
    }

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private unsafe struct MonitorDevice
    {
        public int Size;
        public fixed char Name[32], Description[128];
        public int Flags;
        public fixed char Id[128], Key[128];
    }

    [DllImport("user32.dll")] private static extern nint MonitorFromPoint(Point point, int flags);
    [DllImport("user32.dll", ExactSpelling = true)]
    private static extern bool GetMonitorInfoW(nint monitor, ref MonitorInfo info);
    [DllImport("user32.dll", ExactSpelling = true, CharSet = CharSet.Unicode)]
    private static extern unsafe bool EnumDisplayDevicesW(char* adapter, uint index, ref MonitorDevice device, uint flags);

    private unsafe nint RequireMonitor(Rectangle bounds)
    {
        var monitor = MonitorFromPoint(bounds.Location, 0 /* MONITOR_DEFAULTTONULL */);
        var info = new MonitorInfo { Size = sizeof(MonitorInfo) };
        if (monitor == 0 || !GetMonitorInfoW(monitor, ref info) ||
            Rectangle.FromLTRB(info.Left, info.Top, info.Right, info.Bottom) != bounds)
            throw new InvalidDataException("The selected display changed.");

        // Windows can recycle both coordinates and DISPLAYn on reconfiguration.
        // Match the same key the user selected in MainWindow.Displays, including
        // its per-adapter fallback when the display has no monitor interface.
        if (ExpectedMonitorKey.Length == 0)
        {
            if ((info.Flags & 1 /* MONITORINFOF_PRIMARY */) == 0)
                throw new InvalidDataException("Waiting for the new primary display.");
        }
        else
        {
            var device = new MonitorDevice { Size = sizeof(MonitorDevice) };
            bool hasId = EnumDisplayDevicesW(info.Device, 0, ref device, 1 /* EDD_GET_DEVICE_INTERFACE_NAME */) &&
                         device.Id[0] != 0;
            var actual = hasId ? new ReadOnlySpan<char>(device.Id, 128) : new ReadOnlySpan<char>(info.Device, 32);
            int length = actual.IndexOf('\0');
            if (length <= 0 || !actual[..length].Equals(ExpectedMonitorKey, StringComparison.OrdinalIgnoreCase))
                throw new InvalidDataException("The selected monitor is no longer at these coordinates.");
        }
        return monitor;
    }

    private void ResetCapture()
    {
        capture?.Dispose();
        capture = null;
    }

    public void Dispose()
    {
        if (disposed) return;
        disposed = true;
        ResetCapture();
    }

    private static Bitmap GdiCapture(Rectangle source, Size output)
    {
        var bitmap = new Bitmap(output.Width, output.Height, PixelFormat.Format32bppRgb);
        try
        {
            using var graphics = Graphics.FromImage(bitmap);
            nint dst = graphics.GetHdc();
            try
            {
                nint screen = GetDC(0);
                if (screen == 0) throw new InvalidOperationException("Screen capture is unavailable.");
                try
                {
                    SetStretchBltMode(dst, 4 /* HALFTONE */);
                    SetBrushOrgEx(dst, 0, 0, 0);
                    if (!StretchBlt(dst, 0, 0, output.Width, output.Height, screen,
                        source.X, source.Y, source.Width, source.Height, 0x40CC0020 /* SRCCOPY | CAPTUREBLT */))
                        throw new Win32Exception(Marshal.GetLastWin32Error(), "Failed to capture Windows display.");
                    DrawCursor(dst, source, output);
                }
                finally { ReleaseDC(0, screen); }
            }
            finally { graphics.ReleaseHdc(dst); }
            return bitmap;
        }
        catch { bitmap.Dispose(); throw; }
    }

    private static void DrawCursor(nint dst, Rectangle source, Size output)
    {
        var cursor = new CursorInfo { Size = Marshal.SizeOf<CursorInfo>() };
        if (!GetCursorInfo(ref cursor) || cursor.Flags != 1 || !source.Contains(cursor.Position) ||
            !GetIconInfo(cursor.Cursor, out var icon)) return;
        try
        {
            int x = (int)Math.Round((cursor.Position.X - source.X) * (double)output.Width / source.Width);
            int y = (int)Math.Round((cursor.Position.Y - source.Y) * (double)output.Height / source.Height);
            // Render at native icon size even when downsampled. Anchor on the hotspot.
            DrawIconEx(dst, x - icon.HotX, y - icon.HotY, cursor.Cursor, 0, 0, 0, 0, 3 /* DI_NORMAL */);
        }
        finally
        {
            if (icon.Mask != 0) DeleteObject(icon.Mask);
            if (icon.Color != 0) DeleteObject(icon.Color);
        }
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct CursorInfo
    {
        internal int Size, Flags;
        internal nint Cursor;
        internal Point Position;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct IconInfo
    {
        internal int IsIcon, HotX, HotY;
        internal nint Mask, Color;
    }

    [DllImport("user32.dll")] private static extern nint GetDC(nint hwnd);
    [DllImport("user32.dll")] private static extern int ReleaseDC(nint hwnd, nint dc);
    [DllImport("gdi32.dll")] private static extern int SetStretchBltMode(nint dc, int mode);
    [DllImport("gdi32.dll")] private static extern bool SetBrushOrgEx(nint dc, int x, int y, nint old);
    [DllImport("gdi32.dll", SetLastError = true)]
    private static extern bool StretchBlt(nint dst, int x, int y, int width, int height,
        nint src, int sx, int sy, int sw, int sh, uint operation);
    [DllImport("user32.dll")] private static extern bool GetCursorInfo(ref CursorInfo info);
    [DllImport("user32.dll")] private static extern bool GetIconInfo(nint cursor, out IconInfo info);
    [DllImport("gdi32.dll")] private static extern bool DeleteObject(nint handle);
    [DllImport("user32.dll")]
    private static extern bool DrawIconEx(nint dc, int x, int y, nint icon, int width, int height,
        uint step, nint brush, uint flags);
}
