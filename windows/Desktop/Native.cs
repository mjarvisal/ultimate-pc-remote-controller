using System;
using System.ComponentModel;
using System.Drawing;
using System.Runtime.InteropServices;

namespace UltimateRemote;

// Deliberately use a nested union. INPUT's second member starts at offset 8
// on 64-bit Windows and offset 4 on 32-bit Windows.
internal static class Native
{
    [StructLayout(LayoutKind.Sequential)]
    internal struct Input
    {
        internal uint Type;
        internal Union Data;
    }

    [StructLayout(LayoutKind.Explicit)]
    internal struct Union
    {
        [FieldOffset(0)] internal MouseInput Mouse;
        [FieldOffset(0)] internal KeyboardInput Keyboard;
    }

    [StructLayout(LayoutKind.Sequential)]
    internal struct MouseInput
    {
        internal int Dx, Dy, Data;
        internal uint Flags, Time;
        internal nuint ExtraInfo;
    }

    [StructLayout(LayoutKind.Sequential)]
    internal struct KeyboardInput
    {
        internal ushort VirtualKey, Scan;
        internal uint Flags, Time;
        internal nuint ExtraInfo;
    }

    [StructLayout(LayoutKind.Sequential)]
    internal struct PointerInfo
    {
        internal uint Type, Id, FrameId, Flags;
        internal nint Source, Window;
        internal Point Pixel, Himetric, PixelRaw, HimetricRaw;
        internal uint Time, HistoryCount;
        internal int Data;
        internal uint KeyStates;
        internal ulong PerformanceCount;
        internal uint ButtonChange;
    }

    [StructLayout(LayoutKind.Sequential)]
    internal struct TouchInfo
    {
        internal PointerInfo Pointer;
        internal uint Flags, Mask;
        internal int Left, Top, Right, Bottom;
        internal int RawLeft, RawTop, RawRight, RawBottom;
        internal uint Orientation, Pressure;
    }

    [DllImport("user32.dll", SetLastError = true)]
    private static extern uint SendInput(uint count, [In] Input[] inputs, int inputSize);

    [DllImport("user32.dll", SetLastError = true)]
    internal static extern bool InitializeTouchInjection(uint maxContacts, uint mode);

    [DllImport("user32.dll", SetLastError = true)]
    internal static extern bool InjectTouchInput(uint count, [In] TouchInfo[] contacts);

    [DllImport("user32.dll")]
    private static extern int GetSystemMetrics(int index);

    [DllImport("kernel32.dll")]
    private static extern uint GetCurrentThreadId();

    [DllImport("user32.dll")]
    private static extern nint GetThreadDesktop(uint threadId);

    [DllImport("user32.dll", EntryPoint = "GetUserObjectInformationW", ExactSpelling = true)]
    private static extern bool GetUserObjectInformation(nint handle, int index, out int result, int size, out int needed);

    internal static Size PrimarySize => new(GetSystemMetrics(0), GetSystemMetrics(1));

    // UOI_IO is true only for the desktop currently receiving user input.
    // Never switch desktops, including during UAC prompts and screen lock.
    internal static bool IsInputDesktop =>
        GetUserObjectInformation(GetThreadDesktop(GetCurrentThreadId()), 6, out var active, 4, out _) && active != 0;

    internal static void RequireDesktop()
    {
        if (!IsInputDesktop)
            throw new InvalidOperationException("Return to the unlocked Windows desktop.");
    }

    internal static void Send(params Input[] inputs)
    {
        if (inputs.Length == 0) return;
        RequireDesktop();
        if (SendInput((uint)inputs.Length, inputs, Marshal.SizeOf<Input>()) != inputs.Length)
            throw new Win32Exception(Marshal.GetLastWin32Error(),
                "Windows blocked input. Check the target window's privilege level.");
    }
}
