using Windows.UI.Input.Preview.Injection;
using Windows.Gaming.Input;

namespace UltimateRemote;

// InputInjector requires package capability inputInjectionBrokered. An unpackaged
// desktop build may only have access to the explicit, opt-in keyboard profile.
internal sealed class Gamepad(DesktopInput input) : IDisposable
{
    private readonly XboxWorker xbox = new(() => new XboxViGEm());
    private GamepadMode mode;
    private string windowsStatus = "Waiting for gamepad input.";
    public string Status => mode switch {
        GamepadMode.Xbox360 => xbox.Status,
        GamepadMode.Windows => windowsStatus,
        _ => "Gamepad input disabled."
    };

    public void Start(GamepadMode selected)
    {
        if (selected == mode) return;
        Reset();
        mode = selected;
        if (mode == GamepadMode.Xbox360) xbox.Start();
    }

    private InputInjector? injector;
    private bool initialized;
    private readonly HashSet<int> held = [];
    public string? Update(int buttons, float lx, float ly, float rx, float ry, float lt, float rt)
    {
        if (mode == GamepadMode.Xbox360) {
            xbox.Send(XboxReport.FromPhone(buttons, lx, ly, rx, ry, lt, rt));
            return null;
        }
        if (mode != GamepadMode.Windows) return null;
        string? status = null;
        if (!initialized) {
            initialized = true;
            try {
                injector = InputInjector.TryCreate();
                injector?.InitializeGamepadInjection();
            } catch { injector = null; }
            windowsStatus = status = injector == null ? "Gamepad · keyboard mapping" : "Gamepad · Windows virtual controller";
        }
        if (injector != null) {
            injector.InjectGamepadInput(new InjectedInputGamepadInfo {
                Buttons = (GamepadButtons)buttons,
                LeftThumbstickX = lx, LeftThumbstickY = ly,
                RightThumbstickX = rx, RightThumbstickY = ry,
                LeftTrigger = lt, RightTrigger = rt
            });
        } else {
            // Fixed keyboard profile. Never repeat a press until it is released.
            Set('W', ly > .4); Set('S', ly < -.4); Set('A', lx < -.4); Set('D', lx > .4);
            Set(0x26, ry > .4 || (buttons & 64) != 0); Set(0x28, ry < -.4 || (buttons & 128) != 0);
            Set(0x25, rx < -.4 || (buttons & 256) != 0); Set(0x27, rx > .4 || (buttons & 512) != 0);
            int[] map = [27,9,32,'C','R','F',0,0,0,0,'Q','E',0xA0,0xA2];
            for (int i=0; i<map.Length; i++) if (map[i] != 0) Set(map[i], (buttons & 1<<i) != 0);
            Set('Z',lt > .5); Set('X',rt > .5);
        }
        return status;
    }
    private void Set(int vk, bool down)
    {
        if (down ? held.Add(vk) : held.Remove(vk)) input.Key(vk,down);
    }
    public void Neutral()
    {
        if (mode == GamepadMode.Xbox360) xbox.Neutral();
        else if (mode == GamepadMode.Windows && initialized) Update(0,0,0,0,0,0,0);
    }

    public void Dispose()
    {
        Reset();
        xbox.Dispose();
    }

    public void Reset()
    {
        if (mode == GamepadMode.Xbox360) xbox.Stop();
        mode = GamepadMode.Off;
        windowsStatus = "Waiting for gamepad input.";
        initialized = false;
        try { injector?.UninitializeGamepadInjection(); } catch { }
        injector = null;
        foreach (var key in held) { try { input.Key(key,false); } catch { } }
        held.Clear();
    }
}
