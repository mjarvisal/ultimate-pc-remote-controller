namespace UltimateRemote;

internal enum FocusState { Inactive, Editable, Blocked }
internal enum FocusRole { Other, Edit, Document, Combo, Custom }

// Decisions depend only on editor metadata. No control name, contents,
// keystrokes or selection are needed to determine whether to offer the IME.
internal static class FocusPolicy
{
    internal static FocusState Classify(FocusRole role, bool enabled, bool password,
        bool? readOnly, string className, bool textPattern)
    {
        if (!enabled || password || readOnly == true) return FocusState.Blocked;
        bool namedEditor = className[(className.LastIndexOf('.') + 1)..] is
            "TextBox" or "RichEditBox" or "AutoSuggestBox" or "SearchBox" or "TextBoxView";
        bool editable = role switch
        {
            FocusRole.Edit => true, // Some XAML edits do not expose ValuePattern.
            FocusRole.Document => readOnly == false,
            FocusRole.Combo => readOnly == false || namedEditor,
            FocusRole.Custom => namedEditor || (textPattern && readOnly == false),
            _ => false
        };
        return editable ? FocusState.Editable : FocusState.Inactive;
    }

    internal static FocusState NativeEdit(string className, int style, bool ownsCaret)
    {
        if (!className.Equals("Edit", StringComparison.OrdinalIgnoreCase) &&
            !className.StartsWith("RichEdit", StringComparison.OrdinalIgnoreCase) &&
            !className.StartsWith("WindowsForms10.EDIT.", StringComparison.OrdinalIgnoreCase))
            return FocusState.Inactive;
        const int disabled = 0x08000000, password = 0x20, readOnly = 0x0800;
        if ((style & (disabled | password | readOnly)) != 0) return FocusState.Blocked;
        return ownsCaret && style != 0 ? FocusState.Editable : FocusState.Inactive;
    }
}

// Re-offer after an explicit click in a field that still has focus, but
// never keep opening a keyboard the user dismissed. Ignore a single missing
// focus sample while the shell swaps editors. Protected fields hide at once.
internal sealed class FocusChanges
{
    private (Guid Owner, long Click) last;
    private bool visible, missing;

    internal bool ShouldSend((Guid Owner, long Click) context, FocusState status)
    {
        if (context.Owner != last.Owner) visible = missing = false;
        bool wasMissing = missing;
        missing = status == FocusState.Inactive;
        if (status == FocusState.Editable) return !visible || last.Click != context.Click;
        return visible && (!missing || wasMissing);
    }

    internal void Delivered((Guid Owner, long Click) context, bool show)
    {
        last = context;
        visible = show;
    }
}
