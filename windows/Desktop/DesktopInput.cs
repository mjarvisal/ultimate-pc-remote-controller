using System;
using System.Collections.Generic;
using System.ComponentModel;
using System.Drawing;
using System.IO;
using System.Runtime.InteropServices;
using System.Threading;
using static UltimateRemote.Native;

namespace UltimateRemote;

// One owner at a time. The transport must serialize accepted commands, detach
// the previous owner and Reset() before assigning ownership to a new session.
internal sealed partial class DesktopInput : IDisposable
{
    private readonly object gate = new();
    private readonly PrecisionPad pad;
    public event Action? UsingPadFallback;
    private readonly HashSet<int> heldKeys = [];
    private readonly HashSet<int> heldButtons = [];
    private readonly TouchInfo[] contacts = new TouchInfo[10];
    private readonly TouchInfo[] frame = new TouchInfo[10];
    private readonly System.Threading.Timer refresh;
    private bool initialized, disposed;
    private int contactCount;

    private const uint InRange = 2, InContact = 4, Cancelled = 0x8000,
        Down = 0x10000, Update = 0x20000, Up = 0x40000;

    public DesktopInput()
    {
        pad = new PrecisionPad(this);
        pad.UsingFallback += () => UsingPadFallback?.Invoke();
        refresh = new System.Threading.Timer(_ => RefreshTouches(), null, Timeout.Infinite, Timeout.Infinite);
    }

    private static Input Mouse(uint flags, int dx = 0, int dy = 0, int data = 0) => new()
    {
        Data = new Union { Mouse = new MouseInput { Flags = flags, Dx = dx, Dy = dy, Data = data } }
    };

    private static Input Keyboard(ushort key, ushort scan, uint flags) => new()
    {
        Type = 1,
        Data = new Union { Keyboard = new KeyboardInput { VirtualKey = key, Scan = scan, Flags = flags } }
    };

    internal static Input VirtualKey(int vk, bool down)
    {
        // The extra high bit on numpad Enter is an application convention.
        // Navigation keys need E0 to remain distinct from numpad keys.
        if (vk != 0x10D && (vk < 8 || vk > 0xFE || vk == 0xE7))
            throw new InvalidDataException("Invalid virtual key.");
        bool extended = vk is 0x10D or 0xA3 or 0xA5 or 0x6F or 0x90 or 0x2C
            or 0x2D or 0x2E or >= 0x21 and <= 0x28 or >= 0x5B and <= 0x5D
            or >= 0xA6 and <= 0xB7;
        return Keyboard((ushort)(vk & 255), 0, (extended ? 1u : 0u) | (down ? 0u : 2u));
    }

    internal static Input[] Unicode(string text)
    {
        if (text.Length > 16384) throw new InvalidDataException("Text commit too long.");
        var inputs = new Input[text.Length * 2];
        // Send UTF-16 code units in order, preserving surrogate pairs, combining
        // marks and IME commits independently of the Windows keyboard layout.
        for (int i = 0; i < text.Length; ++i)
        {
            inputs[2 * i] = Keyboard(0, text[i], 4);
            inputs[2 * i + 1] = Keyboard(0, text[i], 6);
        }
        return inputs;
    }

    public void Move(int dx, int dy)
    {
        lock (gate)
        {
            ObjectDisposedException.ThrowIf(disposed, this);
            Send(Mouse(1, dx, dy));
        }
    }

    public void Wheel(int horizontal, int vertical)
    {
        lock (gate)
        {
            ObjectDisposedException.ThrowIf(disposed, this);
            if (horizontal != 0) Send(Mouse(0x1000, data: horizontal));
            if (vertical != 0) Send(Mouse(0x800, data: vertical));
        }
    }

    private static Input MouseButton(int button, bool down)
    {
        if (button is < 1 or > 3) throw new InvalidDataException("Invalid mouse button.");
        return Mouse((down ? 2u : 4u) << (2 * (button - 1)));
    }

    public void Button(int button, bool down)
    {
        lock (gate)
        {
            ObjectDisposedException.ThrowIf(disposed, this);
            if (heldButtons.Contains(button) == down) return;
            Send(MouseButton(button, down));
            if (down) heldButtons.Add(button);
            else heldButtons.Remove(button);
        }
    }

    public void Text(string s)
    {
        lock (gate)
        {
            ObjectDisposedException.ThrowIf(disposed, this);
            Send(Unicode(s));
        }
    }

    public void Key(int vk, bool down)
    {
        lock (gate)
        {
            ObjectDisposedException.ThrowIf(disposed, this);
            if (!down && !heldKeys.Contains(vk)) return;
            Send(VirtualKey(vk, down));
            if (down) heldKeys.Add(vk);
            else heldKeys.Remove(vk);
        }
    }

    private static bool Normal(float n) => n is >= 0 and <= 1;

    private Rectangle target;
    internal void SetDisplay(Rectangle bounds)
    {
        lock(gate)
        {
            if (disposed) return;
            if (contactCount>0) ClearTouches();
            target=bounds;
        }
    }

    internal static Point ToDesktop(Rectangle screen,float x,float y) =>
        new(screen.X+(int)Math.Round(x*(screen.Width-1)),screen.Y+(int)Math.Round(y*(screen.Height-1)));

    public void Touch(int id,int phase,float x,float y,float pressure)
    {
        try { Inject(id,phase,x,y,pressure); }
        catch(Exception error) when(error is Win32Exception or InvalidOperationException)
        {
            // Display rotation and hot-plug can invalidate Win32 touch injection.
            // Retire that contact set only. Preserve held keys, mouse buttons and the lease.
            lock(gate) { if(!disposed) ClearTouches(); }
        }
    }

    private void Inject(int id, int phase, float x, float y, float pressure)
    {
        if (id is < 0 or >= 10 || phase is < 0 or > 3 ||
            !Normal(x) || !Normal(y) || !Normal(pressure))
            throw new InvalidDataException("Invalid contact.");

        lock (gate)
        {
            ObjectDisposedException.ThrowIf(disposed, this);
            RequireDesktop();
            if (!initialized)
            {
                if (!InitializeTouchInjection(10, 3 /* TOUCH_FEEDBACK_NONE */))
                    throw new Win32Exception(Marshal.GetLastWin32Error());
                initialized = true;
            }

            ref TouchInfo finger = ref contacts[id];
            bool active = finger.Pointer.Flags != 0;
            if (!active && phase != 0) return; // A cancelled gesture cannot resume.
            if (active && phase == 0) throw new InvalidDataException("Contact already active.");
            if (target.Width<=0 || target.Height<=0) return;
            var point=ToDesktop(target,x,y);

            if (phase == 2 || phase == 3)
            {
                // UP must exactly match the last reported point on Windows.
                if (phase == 2 && finger.Pointer.Pixel != point)
                {
                    finger.Pointer.Pixel = point;
                    SubmitContacts();
                }
                finger.Pointer.Flags = phase == 2 ? Up : Up | Cancelled;
                SubmitContacts();
                finger = default;
                if (--contactCount == 0) refresh.Change(Timeout.Infinite, Timeout.Infinite);
                return;
            }

            finger = new TouchInfo
            {
                Pointer = new PointerInfo
                {
                    Type = 2, Id = (uint)id, Pixel = point,
                    Flags = InRange | InContact | (active ? Update : Down)
                },
                Mask = 4, // TOUCH_MASK_PRESSURE
                Pressure = (uint)Math.Round(pressure * 1024)
            };
            SubmitContacts();
            finger.Pointer.Flags = InRange | InContact | Update;
            if (!active && ++contactCount == 1) refresh.Change(35, 35);
        }
    }

    private void SubmitContacts()
    {
        int count = 0;
        foreach (var contact in contacts)
            if (contact.Pointer.Flags != 0) frame[count++] = contact;
        if (count == 0) return;
        for (int attempt = 0; ; ++attempt)
        {
            if (InjectTouchInput((uint)count, frame)) return;
            int error = Marshal.GetLastWin32Error();
            // The API rejects two frames less than 0.1 ms apart.
            if (error != 21 /* ERROR_NOT_READY */ || attempt >= 2)
                throw new Win32Exception(error, "Windows rejected the touch frame.");
            Thread.Sleep(1);
        }
    }

    private void RefreshTouches()
    {
        lock (gate)
        {
            if (disposed || contactCount == 0) return;
            try
            {
                RequireDesktop();
                SubmitContacts(); // Keep stationary contacts held until release or timeout.
            }
            catch (Exception ex) when (ex is Win32Exception or InvalidOperationException)
            {
                ClearTouches();
            }
        }
    }

    private void ClearTouches()
    {
        refresh.Change(Timeout.Infinite, Timeout.Infinite);
        foreach (ref var touch in contacts.AsSpan())
            if (touch.Pointer.Flags != 0) touch.Pointer.Flags = Cancelled | Up;
        try { if (IsInputDesktop) SubmitContacts(); }
        catch (Win32Exception) { /* Windows cancels touch on display change. */ }
        Array.Clear(contacts);
        contactCount = 0;
    }

    public void Pad(int id, int phase, float x, float y, float pressure)
    {
        lock (gate)
        {
            ObjectDisposedException.ThrowIf(disposed, this);
            pad.Update(id, phase, x, y, pressure);
        }
    }

    public void Reset()
    {
        lock (gate)
        {
            if (disposed) return;
            ClearTouches();
            pad.Reset();
            // Release only events owned by this controller. Attempt each even
            // if another release was blocked by the current input desktop.
            foreach (var key in heldKeys) TryRelease(VirtualKey(key, false));
            foreach (var button in heldButtons) TryRelease(MouseButton(button, false));
            heldKeys.Clear();
            heldButtons.Clear();
        }
    }

    private static void TryRelease(Input item)
    {
        try { Send(item); }
        catch (Exception ex) when (ex is Win32Exception or InvalidOperationException) { }
    }

    public void Dispose()
    {
        lock (gate)
        {
            if (disposed) return;
            Reset();
            disposed = true;
            refresh.Dispose();
            pad.Dispose();
        }
    }
}
