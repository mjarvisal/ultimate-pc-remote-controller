using System.Drawing;
using System.IO;

namespace UltimateRemote;

internal static class QrImage
{
    public static Bitmap Render(string payload)
    {
        using var png = new MemoryStream(QrInvite.Png(payload), writable: false);
        using var image = new Bitmap(png);
        return new Bitmap(image);
    }
}
