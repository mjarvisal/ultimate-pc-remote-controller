using System;
using System.Drawing;
using System.IO;

namespace UltimateRemote;

internal static class Viewport
{
    internal static (Rectangle Source, Size Output) Plan(Size desktop,
        float x, float y, float w, float h, int maxWidth, int maxHeight)
    {
        if (desktop.Width <= 0 || desktop.Height <= 0 || maxWidth <= 0 || maxHeight <= 0 ||
            !(x is >= 0 and < 1 && y is >= 0 and < 1 && w is > 0 and <= 1 && h is > 0 and <= 1) ||
            x + w > 1.0001f || y + h > 1.0001f)
            throw new InvalidDataException("Invalid display viewport.");

        int left = Math.Min(desktop.Width - 1, (int)Math.Round(x * desktop.Width));
        int top = Math.Min(desktop.Height - 1, (int)Math.Round(y * desktop.Height));
        int right = Math.Clamp((int)Math.Round((x + w) * desktop.Width), left + 1, desktop.Width);
        int bottom = Math.Clamp((int)Math.Round((y + h) * desktop.Height), top + 1, desktop.Height);
        Rectangle source = Rectangle.FromLTRB(left, top, right, bottom);
        double scale = Math.Min(1, Math.Min((double)Math.Min(maxWidth, 2048) / source.Width,
            (double)Math.Min(maxHeight, 2048) / source.Height));
        var output = new Size(Math.Max(1, (int)Math.Round(source.Width * scale)),
                              Math.Max(1, (int)Math.Round(source.Height * scale)));
        return (source, output);
    }
}
