using System.Drawing;
using System.Drawing.Imaging;

namespace UltimateRemote;

// Hardware and software video share the same top-down, limited-range Rec.709 input.
internal static class EncoderBitmap
{
    internal static unsafe void WriteNv12(Bitmap frame, Span<byte> dst)
    {
        int width = frame.Width, height = frame.Height;
        var bitmap = frame.LockBits(new Rectangle(0, 0, width, height), ImageLockMode.ReadOnly, PixelFormat.Format32bppRgb);
        try
        {
            var start = (byte*)bitmap.Scan0;
            if (bitmap.Stride < 0) start += checked(bitmap.Stride * (height - 1));
            var source = new ReadOnlySpan<byte>(start, checked(Math.Abs(bitmap.Stride) * height));
            EncoderFrame.ToNv12(source, bitmap.Stride, width, height, dst);
        }
        finally { frame.UnlockBits(bitmap); }
    }
}
