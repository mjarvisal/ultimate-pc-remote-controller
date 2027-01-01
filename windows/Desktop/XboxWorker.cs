namespace UltimateRemote;

// Full snapshots. Android reports up as positive Y for both sticks, as XInput does.
internal readonly record struct XboxReport(ushort Buttons, short LX, short LY, short RX, short RY, byte LT, byte RT)
{
    internal static XboxReport FromPhone(int buttons, float lx, float ly, float rx, float ry, float lt, float rt)
    {
        // Windows.Gaming.Input and XUSB use different button masks.
        int mask = ((buttons & 0x03c0) >> 6)   // D-pad
                 | ((buttons & 0x0003) << 4)   // Menu, View -> Start, Back
                 | ((buttons & 0x3000) >> 6)   // Thumb clicks
                 | ((buttons & 0x0c00) >> 2)   // Shoulders
                 | ((buttons & 0x003c) << 10); // ABXY
        static short Stick(float v) => (short)MathF.Round(Math.Clamp(v, -1, 1) * (v < 0 ? 32768 : 32767));
        static byte Trigger(float v) => (byte)MathF.Round(Math.Clamp(v, 0, 1) * 255);
        return new((ushort)mask, Stick(lx), Stick(ly), Stick(rx), Stick(ry), Trigger(lt), Trigger(rt));
    }
}

internal interface IXboxDevice : IDisposable
{
    void Connect();
    void Send(XboxReport report);
}

internal sealed class XboxUnavailable(string message) : Exception(message);

// One SDK owner per authenticated phone. Hotplug, PnP enumeration and SDK teardown
// can block, so they never run under the session gate or the queue lock.
internal sealed class XboxWorker(Func<IXboxDevice> create) : IDisposable
{
    // Serialize the shared four-slot probe and device enumeration across phones.
    // Once connected, each target has its own client, queue and thread. A slow
    // attach cannot delay another phone's updates or release on disconnect.
    private static readonly object AttachGate = new();
    private const int Capacity = 64;
    private readonly object sync = new();
    private readonly Queue<XboxReport> queue = new(Capacity);
    private Thread? thread;
    private long generation;
    private bool enabled, ready, closed;
    private string status = "Xbox controller disconnected.";

    internal string Status { get { lock (sync) return status; } }

    internal void Start()
    {
        lock (sync) {
            if (closed || enabled) return;
            generation++;
            enabled = true;
            ready = false;
            queue.Clear();
            status = "Connecting Xbox 360 controller through ViGEmBus…";
            if (thread == null) {
                try {
                    thread = new Thread(Run) { IsBackground = true, Name = "Xbox controller" };
                    thread.Start();
                } catch {
                    thread = null;
                    enabled = false;
                    status = "Xbox worker unavailable. Reconnect to retry.";
                }
            }
            Monitor.Pulse(sync);
        }
    }

    internal void Send(XboxReport report)
    {
        lock (sync) {
            if (!enabled) return;
            // Keep only the current state during enumeration or overload. A full
            // queue cannot strand a held button by losing its release.
            if (!ready || queue.Count >= Capacity) queue.Clear();
            queue.Enqueue(report);
            Monitor.Pulse(sync);
        }
    }

    internal void Neutral()
    {
        lock (sync) {
            if (!enabled) return;
            queue.Clear();
            queue.Enqueue(default);
            Monitor.Pulse(sync);
        }
    }

    internal void Stop()
    {
        lock (sync) {
            generation++;
            enabled = ready = false;
            status = "Xbox controller disconnected.";
            queue.Clear();
            Monitor.Pulse(sync);
        }
    }

    public void Dispose()
    {
        lock (sync) {
            closed = true;
            Stop();
        }
    }

    private void Run()
    {
        while (true) {
            long owner;
            lock (sync) {
                while (!closed && !enabled) Monitor.Wait(sync);
                if (closed) return;
                owner = generation;
            }
            IXboxDevice? device = null;
            bool attached = false;
            try {
                long deadline = Environment.TickCount64 + 3000;
                while (!Monitor.TryEnter(AttachGate, 50)) {
                    lock (sync) if (generation != owner) break;
                    if (Environment.TickCount64 >= deadline)
                        throw new XboxUnavailable("Xbox driver is busy. Reconnect to retry.");
                }
                if (!Monitor.IsEntered(AttachGate)) continue;
                try {
                    lock (sync) if (owner != generation) continue;
                    device = create();
                    device.Connect();
                    attached = true;
                } finally { Monitor.Exit(AttachGate); }
                device.Send(default);
                lock (sync) {
                    if (owner != generation) continue;
                    ready = true;
                    status = "Xbox 360 controller connected via ViGEmBus.";
                }
                while (true) {
                    XboxReport report;
                    lock (sync) {
                        while (generation == owner && queue.Count == 0) Monitor.Wait(sync);
                        if (generation != owner) break;
                        report = queue.Dequeue();
                    }
                    device.Send(report);
                }
            } catch (Exception ex) {
                lock (sync) {
                    if (generation == owner) {
                        enabled = ready = false;
                        queue.Clear();
                        status = ex is XboxUnavailable ? ex.Message :
                            attached ? "Xbox input failed. Check ViGEmBus and reconnect." :
                            "Xbox attachment failed. Check ViGEmBus and reconnect.";
                    }
                }
            } finally {
                // A failed attach can still have allocated the native target.
                // Tear it down before allowing a newer phone to own a device.
                if (attached) try { device!.Send(default); } catch { }
                try { device?.Dispose(); } catch { }
            }
        }
    }
}
