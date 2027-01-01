using System.Drawing;
using UltimateRemote;
using static System.Buffers.Binary.BinaryPrimitives;
using static UltimateRemote.FocusState;

internal static class HintPreviewChecks
{
    internal static void Run()
    {
        int count = 0;
        void Require(bool ok, string description)
        {
            if (!ok) throw new Exception(description);
            ++count;
        }

        FocusState Control(FocusRole role, string name = "", bool? readOnly = null, bool text = false,
            bool password = false, bool enabled = true) =>
            FocusPolicy.Classify(role, enabled, password, readOnly, name, text);
        Require(Control(FocusRole.Edit) == Editable, "Plain edit without ValuePattern");
        Require(Control(FocusRole.Custom, "Microsoft.UI.Xaml.Controls.AutoSuggestBox") == Editable,
            "Focused XAML search");
        Require(Control(FocusRole.Combo, readOnly: false) == Editable, "Editable combo");
        Require(Control(FocusRole.Document, readOnly: false, text: true) == Editable, "Writable document");
        Require(Control(FocusRole.Custom, "CustomPresenter", false, true) == Editable, "Nested text presenter");
        Require(Control(FocusRole.Custom, "SearchBox", true, true) == Blocked, "Read-only precedence");
        Require(Control(FocusRole.Edit, "TextBox", password: true) == Blocked, "No hint on password");
        Require(Control(FocusRole.Edit, enabled: false) == Blocked, "No hint on disabled field");
        Require(Control(FocusRole.Other, "TextBox") == Inactive, "Unrelated control");
        Require(Control(FocusRole.Custom, "ListView", false) == Inactive, "Explorer list");
        Require(Control(FocusRole.Combo) == Inactive, "Non-editable combo");
        Require(Control(FocusRole.Document, text: true) == Inactive, "Document without writability signal");
        const int child = 0x40000000;
        Require(FocusPolicy.NativeEdit("Edit", child, true) == Editable, "Native caret");
        Require(FocusPolicy.NativeEdit("RICHEDIT50W", child, true) == Editable, "Rich Edit caret");
        Require(FocusPolicy.NativeEdit("Edit", child | 0x20, true) == Blocked, "Native password");
        Require(FocusPolicy.NativeEdit("Edit", child | 0x800, true) == Blocked, "Native read-only");
        Require(FocusPolicy.NativeEdit("Edit", child, false) == Inactive, "Unfocused edit");
        Require(FocusPolicy.NativeEdit("BrowserWindow", child, true) == Inactive, "Untrusted caret");

        var changes = new FocusChanges();
        var owner = Guid.NewGuid();
        Require(!changes.ShouldSend((owner, 0), Inactive), "Leave manual keyboard alone");
        Require(changes.ShouldSend((owner, 1), Editable), "Initial text focus");
        Require(changes.ShouldSend((owner, 1), Editable), "Retry undelivered hint");
        changes.Delivered((owner, 1), true);
        Require(!changes.ShouldSend((owner, 1), Editable), "No repeated prompts");
        Require(!changes.ShouldSend((owner, 1), Inactive), "Transient focus loss");
        Require(!changes.ShouldSend((owner, 1), Editable), "Focus recovered");
        Require(changes.ShouldSend((owner, 2), Editable), "Click again in the same editor");
        changes.Delivered((owner, 2), true);
        Require(!changes.ShouldSend((owner, 2), Inactive) && changes.ShouldSend((owner, 2), Inactive),
            "Hide on sustained focus loss");
        changes.Delivered((owner, 2), false);
        Require(!changes.ShouldSend((owner, 2), Inactive), "Suppress duplicate hide");
        changes.Delivered((owner, 2), true);
        Require(changes.ShouldSend((owner, 2), Blocked), "No grace period on blocked field");
        Require(changes.ShouldSend((Guid.NewGuid(), 2), Editable), "New controller gets initial hint");

        var request = new byte[32];
        WriteSingleBigEndian(request.AsSpan(8), 1f);
        WriteSingleBigEndian(request.AsSpan(12), 1f);
        WriteInt32BigEndian(request.AsSpan(16), 1920);
        WriteInt32BigEndian(request.AsSpan(20), 1080);
        request[24] = 2;
        request[25] = 60;
        WriteInt32BigEndian(request.AsSpan(28), 8000);
        var bounds = new Rectangle(-1920, 0, 1920, 1080);
        PreviewJob Job(bool radio = false, bool hardware = true) =>
            PreviewJob.Parse(owner, 5, bounds, request, true, radio, hardware);
        var standard = Job().ForCapture("monitor", false);
        Require(!standard.GdiOnly && standard.Fps == 60 && standard.Codec == 2, "Default WGC unchanged");
        var compatibility = Job().ForCapture("monitor", true);
        Require(compatibility.GdiOnly && compatibility.Fps == 15 && compatibility.Codec == 0,
            "GDI forces capped JPEG");
        Require(compatibility.Display == bounds && compatibility.Revision == 5 &&
            compatibility.MonitorKey == "monitor" && compatibility.MaxW == 1920, "Display metadata preserved");
        Require(Job(true).ForCapture("monitor", true) is { GdiOnly: true, Fps: 3, Codec: 0, MaxW: 512 },
            "Bluetooth limits preserved");
        Require(Job(hardware: false).ForCapture("monitor", false) is { GdiOnly: false, Fps: 15, Codec: 0 },
            "Hardware permission stays independent");
        PreviewJob Cpu(bool radio = false, string? path = "ffmpeg.exe") =>
            PreviewJob.Parse(owner, 5, bounds, request, true, radio, false, path);
        Require(Cpu() is { Codec: 2, Fps: 30, Kbps: 8000, FfmpegPath: "ffmpeg.exe" }, "CPU HEVC rate cap");
        Require(Cpu(path: "") is { Codec: 0, Fps: 15, FfmpegPath: null }, "No executable uses JPEG");
        Require(Cpu(true) is { Codec: 0, Fps: 3, FfmpegPath: null }, "No FFmpeg over Bluetooth");
        Require(Cpu().ForCapture("monitor", true) is { Codec: 0, Fps: 15, FfmpegPath: null }, "GDI uses JPEG");
        request[24] = 0;
        Require(Cpu() is { Codec: 0, Fps: 15, FfmpegPath: null }, "Phone can request JPEG");
        request[24] = 1;
        request[25] = 5;
        Require(Cpu() is { Codec: 1, Fps: 5, FfmpegPath: "ffmpeg.exe" }, "CPU H.264 low rate");
        Require(Job().ForCapture("monitor", true).Fps == 5, "Limit never raises requested rate");

        Console.WriteLine($"{count} focus hint and preview checks passed.");
    }
}
