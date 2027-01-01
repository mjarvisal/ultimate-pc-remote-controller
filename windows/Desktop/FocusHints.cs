using System.Runtime.InteropServices;
using System.Text;
using System.Windows.Automation;

namespace UltimateRemote;

// UI Automation can block on third-party providers. Use one MTA pool worker
// and never hold a lock across a query. Only a yes/no hint goes to the phone.
internal sealed class FocusHints(Host host) : IDisposable
{
    private readonly object gate = new();
    private System.Threading.Timer? timer;
    private FocusChanges changes = new();
    private int busy, generation;

    internal void Enable(bool value)
    {
        lock (gate)
        {
            generation++;
            if (!value && timer != null) host.DisableHints();
            timer?.Dispose();
            changes = new();
            timer = value ? new System.Threading.Timer(Check, generation, 0, 175) : null;
        }
    }

    private void Check(object? token)
    {
        if (Interlocked.Exchange(ref busy, 1) != 0) return;
        try
        {
            lock (gate) if (timer == null || generation != (int)token!) return;
            var context = host.FocusContext;
            if (context.Owner == Guid.Empty) return;
            var status = Probe();
            lock (gate)
            {
                if (timer == null || generation != (int)token!) return;
                bool show = status == FocusState.Editable;
                if (changes.ShouldSend(context, status) && host.TryHint(context, show))
                    changes.Delivered(context, show);
            }
        }
        catch (Exception) { /* A missing automation provider must never break input. */ }
        finally { Volatile.Write(ref busy, 0); }
    }

    private static FocusState Probe()
    {
        if (!Native.IsInputDesktop) return FocusState.Blocked;
        if (!TryForeground(out var before)) return FocusState.Inactive;
        var native = NativeEditor(before);
        if (native == FocusState.Blocked) return native;
        FocusState editor;
        try { editor = AutomationEditor(); }
        catch (Exception) { editor = FocusState.Inactive; } // The focused provider can disappear.
        if (!Native.IsInputDesktop) return FocusState.Blocked;
        if (!TryForeground(out var after) || before.Active != after.Active || before.Focus != after.Focus)
            return FocusState.Inactive;
        return editor == FocusState.Inactive ? native : editor;
    }

    private static FocusState AutomationEditor()
    {
        // FocusedElement already identifies the focus owner. Embedded edits
        // can report HasKeyboardFocus on a child or parent instead.
        var target = AutomationElement.FocusedElement;
        int process = 0;
        for (int depth = 0; target != null && depth <= 2; depth++)
        {
            var info = target.Current;
            int id = info.ProcessId;
            if (id == Environment.ProcessId || (depth > 0 && id != process)) return FocusState.Blocked;
            process = id;
            bool enabled = info.IsEnabled, password = info.IsPassword;
            if (!enabled || password) return FocusState.Blocked;
            var type = info.ControlType;
            var role = type == ControlType.Edit ? FocusRole.Edit :
                type == ControlType.Document ? FocusRole.Document :
                type == ControlType.ComboBox ? FocusRole.Combo :
                type == ControlType.Custom || type == ControlType.Pane ? FocusRole.Custom : FocusRole.Other;
            if (role != FocusRole.Other)
            {
                bool? readOnly = null;
                if (target.TryGetCurrentPattern(ValuePattern.Pattern, out object value))
                    readOnly = ((ValuePattern)value).Current.IsReadOnly;
                if (readOnly == true) return FocusState.Blocked;
                bool textPattern = false;
                if ((readOnly == null || role == FocusRole.Custom) &&
                    target.TryGetCurrentPattern(TextPattern.Pattern, out object text))
                {
                    textPattern = true;
                    if (readOnly == null)
                    {
                        var range = ((TextPattern)text).DocumentRange;
                        if (range.GetAttributeValue(TextPattern.IsReadOnlyAttribute) is bool ro) readOnly = ro;
                    }
                }
                var status = FocusPolicy.Classify(role, enabled, password, readOnly, info.ClassName, textPattern);
                if (status != FocusState.Inactive) return status;
            }
            // Explorer's search box may focus a nested text presenter.
            // Never climb from buttons, list items, or other commands.
            if (depth == 2 || (role != FocusRole.Custom && type != ControlType.Text)) break;
            target = TreeWalker.RawViewWalker.GetParent(target);
        }
        return FocusState.Inactive;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct GuiThreadInfo
    {
        public uint Size, Flags;
        public nint Active, Focus, Capture, MenuOwner, MoveSize, Caret;
        public int Left, Top, Right, Bottom;
    }

    [DllImport("user32.dll")] private static extern bool GetGUIThreadInfo(uint thread, ref GuiThreadInfo info);
    [DllImport("user32.dll")] private static extern uint GetWindowThreadProcessId(nint window, out uint process);
    [DllImport("user32.dll", ExactSpelling = true, CharSet = CharSet.Unicode)]
    private static extern int GetClassNameW(nint window, StringBuilder name, int maximum);
    [DllImport("user32.dll", ExactSpelling = true)]
    private static extern int GetWindowLongW(nint window, int index);

    private static bool TryForeground(out GuiThreadInfo info)
    {
        info = new() { Size = (uint)Marshal.SizeOf<GuiThreadInfo>() };
        const uint menusOrMove = 0x1e;
        return GetGUIThreadInfo(0, ref info) && info.Active != 0 && (info.Flags & menusOrMove) == 0;
    }

    private static FocusState NativeEditor(GuiThreadInfo info)
    {
        if (info.Focus == 0) return FocusState.Inactive;
        if (GetWindowThreadProcessId(info.Focus, out uint id) == 0 || id == Environment.ProcessId)
            return FocusState.Blocked;
        var name = new StringBuilder(128);
        if (GetClassNameW(info.Focus, name, name.Capacity) == 0) return FocusState.Inactive;
        return FocusPolicy.NativeEdit(name.ToString(), GetWindowLongW(info.Focus, -16 /* GWL_STYLE */),
            info.Caret == info.Focus);
    }

    public void Dispose() => Enable(false);
}
