using System.Drawing;
using System.IO;
using System.Runtime.InteropServices;
using Windows.Graphics.Capture;
using Windows.Graphics.DirectX;
using Windows.Graphics.DirectX.Direct3D11;
using WinRT;

namespace UltimateRemote;

// Each instance belongs to a single display generation. WGC supplies frames
// independently of the phone. Keep only the most recent unprocessed frame.
// No exclusive desktop duplication, mode changes, or privileged capture flags.
internal sealed unsafe partial class WgcCapture : IDisposable
{
    private readonly object gate = new();
    private readonly Size desktopSize;
    private readonly long started = Environment.TickCount64;
    private IDirect3DDevice? captureDevice;
    private GraphicsCaptureItem? item;
    private Direct3D11CaptureFramePool? pool;
    private GraphicsCaptureSession? session;
    private Direct3D11CaptureFrame? latest;
    private Exception? poolError;
    private volatile bool closed;
    internal bool Closed => closed;
    private bool disposed, initialized;
    private int frameRate;
    private Rectangle lastSource;
    private long lastFrame;

    internal WgcCapture(nint monitor, Size size, int fps)
    {
        desktopSize = size;
        try
        {
            // The thread that owns the worker also disposes the session.
            Check(RoInitialize(1)); // RO_INIT_MULTITHREADED
            initialized = true;
            if (!GraphicsCaptureSession.IsSupported()) throw new NotSupportedException();
            item = CreateItem(monitor);
            var extent = item.Size;
            if (extent.Width != size.Width || extent.Height != size.Height)
                throw new InvalidDataException("Display geometry changed.");
            item.Closed += OnClosed;
            captureDevice = CreateDevice();
            pool = Direct3D11CaptureFramePool.CreateFreeThreaded(captureDevice,
                DirectXPixelFormat.B8G8R8A8UIntNormalized, 2, extent);
            pool.FrameArrived += OnFrame;
            session = pool.CreateCaptureSession(item);
            session.IsCursorCaptureEnabled = true;
            SetRate(fps);
            session.StartCapture();
        }
        catch { Dispose(); throw; }
    }

    private void OnClosed(GraphicsCaptureItem sender, object args)
    {
        lock (gate) { closed = true; Monitor.Pulse(gate); }
    }

    private void OnFrame(Direct3D11CaptureFramePool sender, object args)
    {
        lock (gate)
        {
            if (disposed || closed || poolError != null) return;
            try
            {
                var next = sender.TryGetNextFrame();
                if (next == null) return;
                var previous = latest;
                latest = next;
                previous?.Dispose();
            }
            catch (Exception error) { poolError = error; }
            Monitor.Pulse(gate);
        }
    }

    internal Bitmap? Read(Rectangle source, Size output, int fps)
    {
        SetRate(fps);
        Direct3D11CaptureFrame? frame;
        lock (gate)
        {
            if (!closed && latest == null && lastFrame == 0 && poolError == null)
                Monitor.Wait(gate, 100);
            if (closed) throw new InvalidDataException("The selected display was closed.");
            if (poolError != null)
                System.Runtime.ExceptionServices.ExceptionDispatchInfo.Throw(poolError);
            frame = latest;
            latest = null;
        }

        long now = Environment.TickCount64;
        if (frame == null)
        {
            // A static screen is normal. Bound reuse to avoid freezing the
            // preview silently and fall back to a live GDI sample after that.
            if (lastFrame != 0 && now - lastFrame <= 500 && source == lastSource && output == outputSize)
                return ReadBack();
            if (lastFrame == 0 && now - started > 1500)
                throw new TimeoutException("Windows Graphics Capture did not start.");
            return null;
        }

        using (frame)
        {
            var size = frame.ContentSize;
            if (size.Width != desktopSize.Width || size.Height != desktopSize.Height)
                throw new InvalidDataException("Display geometry changed.");
            using var surface = frame.Surface;
            Render(surface, source, output);
        }
        lastFrame = now;
        lastSource = source;
        return ReadBack();
    }

    // Available on newer systems (IGraphicsCaptureSession5). On older
    // versions only the consumer is paced and excess frames are discarded.
    private void SetRate(int fps)
    {
        fps = Math.Clamp(fps, 1, 120);
        if (frameRate == fps || session == null) return;
        frameRate = fps;
        Guid type = new("67C0EA62-1F85-5061-925A-239BE0AC09CB");
        if (Marshal.QueryInterface(((IWinRTObject)session).NativeObject.ThisPtr, in type, out var control) < 0)
            return;
        try
        {
            var putMinUpdateInterval = (delegate* unmanaged[Stdcall]<nint, long, int>)Slot(control, 7);
            // The property is advisory. Some drivers reject unsupported intervals.
            _ = putMinUpdateInterval(control, TimeSpan.TicksPerSecond / fps);
        }
        finally { Marshal.Release(control); }
    }

    private static GraphicsCaptureItem CreateItem(nint monitor)
    {
        const string name = "Windows.Graphics.Capture.GraphicsCaptureItem";
        Guid interopId = new("3628E81B-3CAC-4C60-B7F4-23CE0E0C3356");
        Guid itemId = new("79C3F95B-31F7-4EC2-A464-632EF5D30760");
        nint factory = 0, raw = 0;
        Check(WindowsCreateString(name, name.Length, out nint str));
        try
        {
            Check(RoGetActivationFactory(str, in interopId, out factory));
            var createForMonitor = (delegate* unmanaged[Stdcall]<nint, nint, Guid*, nint*, int>)Slot(factory, 4);
            Check(createForMonitor(factory, monitor, &itemId, &raw));
            return MarshalInspectable<GraphicsCaptureItem>.FromAbi(raw);
        }
        finally
        {
            Release(ref raw);
            Release(ref factory);
            WindowsDeleteString(str);
        }
    }

    public void Dispose()
    {
        Direct3D11CaptureFrame? pending;
        lock (gate)
        {
            if (disposed) return;
            disposed = true;
            pending = latest;
            latest = null;
        }
        // Unsubscribe and close outside the lock. Event handlers may already
        // be on the frame pool's internal thread, waiting for the same lock.
        try { if (pool != null) pool.FrameArrived -= OnFrame; } catch (Exception) { }
        try { if (item != null) item.Closed -= OnClosed; } catch (Exception) { }
        try { pending?.Dispose(); } catch (Exception) { }
        try { session?.Dispose(); } catch (Exception) { }
        try { pool?.Dispose(); } catch (Exception) { }
        try { captureDevice?.Dispose(); } catch (Exception) { }
        session = null;
        pool = null;
        captureDevice = null;
        item = null;
        ReleaseRenderer();
        if (initialized) RoUninitialize();
    }

    [DllImport("combase.dll", ExactSpelling = true)] private static extern int RoInitialize(uint type);
    [DllImport("combase.dll", ExactSpelling = true)] private static extern void RoUninitialize();
    [DllImport("combase.dll", ExactSpelling = true, CharSet = CharSet.Unicode)]
    private static extern int WindowsCreateString(string text, int length, out nint hstring);
    [DllImport("combase.dll", ExactSpelling = true)] private static extern int WindowsDeleteString(nint str);
    [DllImport("combase.dll", ExactSpelling = true)]
    private static extern int RoGetActivationFactory(nint str, in Guid iid, out nint factory);
}
