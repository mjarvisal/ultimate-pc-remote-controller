using System.Runtime.InteropServices;
using Nefarius.ViGEm.Client;
using Nefarius.ViGEm.Client.Exceptions;
using Nefarius.ViGEm.Client.Targets;

namespace UltimateRemote;

// Only our own client and target are owned here. Never touch the driver
// installation, other applications' targets or the streaming host.
internal sealed class XboxViGEm : IXboxDevice
{
    private ViGEmClient? client;
    private IXbox360Controller? pad;

    [StructLayout(LayoutKind.Sequential)]
    private struct XInputState
    {
        public uint Packet;
        public ushort Buttons;
        public byte LeftTrigger, RightTrigger;
        public short LX, LY, RX, RY;
    }

    [DllImport("xinput1_4.dll", ExactSpelling = true)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.System32)]
    private static extern uint XInputGetState(uint index, out XInputState state);

    private static bool SlotsFull()
    {
        // Best effort only. XInput assignment can change during enumeration.
        try {
            for (uint i = 0; i < 4; i++) if (XInputGetState(i, out _) != 0) return false;
            return true;
        } catch (DllNotFoundException) { return false; }
          catch (EntryPointNotFoundException) { return false; }
    }

    public void Connect()
    {
        if (SlotsFull()) throw new XboxUnavailable("All four XInput slots are in use. Free one and reconnect.");
        try {
            client = new ViGEmClient();
            pad = client.CreateXbox360Controller();
            pad.AutoSubmitReport = false;
            pad.Connect();
        } catch (VigemBusNotFoundException) {
            throw new XboxUnavailable("ViGEmBus is missing or stopped. Check the driver and reconnect.");
        } catch (VigemBusVersionMismatchException) {
            throw new XboxUnavailable("Incompatible ViGEmBus version. Check the driver and reconnect.");
        } catch (VigemBusAccessFailedException) {
            throw new XboxUnavailable("Cannot access ViGEmBus. Check driver access and reconnect.");
        } catch (VigemNoFreeSlotException) {
            throw new XboxUnavailable("No free ViGEmBus slot. Disconnect an unused controller and reconnect.");
        }
    }

    public void Send(XboxReport report)
    {
        var target = pad ?? throw new InvalidOperationException();
        target.SetButtonsFull(report.Buttons);
        target.LeftThumbX = report.LX;
        target.LeftThumbY = report.LY;
        target.RightThumbX = report.RX;
        target.RightThumbY = report.RY;
        target.LeftTrigger = report.LT;
        target.RightTrigger = report.RT;
        target.SubmitReport();
    }

    public void Dispose()
    {
        var target = pad;
        var bus = client;
        pad = null;
        client = null;
        try { target?.Disconnect(); } finally {
            try { (target as IDisposable)?.Dispose(); } finally { bus?.Dispose(); }
        }
    }
}
