using System.IO;
using System.Runtime.CompilerServices;

namespace UltimateRemote;

// Each media type has its own sequence headers. Discard these on reset or format change.
internal sealed class EncoderFrame(bool hevc)
{
    private byte[]? vps, sps, pps;

    // Convert top-down BGRX to studio-range Rec.709 NV12, averaging chroma over all
    // four pixels of each 2x2 cell. Negative stride is relative to the final stored row.
    internal static void ToNv12(ReadOnlySpan<byte> bgrx, int stride, int width, int height, Span<byte> nv12)
    {
        int pixels = checked(width * height);
        if (width <= 0 || height <= 0 || ((width | height) & 1) != 0 ||
            Math.Abs((long)stride) < width * 4L ||
            bgrx.Length < Math.Abs((long)stride) * (height - 1) + width * 4L ||
            nv12.Length < pixels * 3L / 2)
            throw new ArgumentException("Expected even dimensions and valid BGRX and NV12 buffers.");
        int uv = pixels;
        for (int y = 0; y < height; y += 2)
        {
            int row = y * width;
            int first = stride >= 0 ? y * stride : (y - height + 1) * stride;
            int second = first + stride;
            for (int x = 0; x < width; x += 2, first += 8, second += 8)
            {
                int b = 0, g = 0, r = 0;
                nv12[row + x] = Luma(bgrx, first, ref b, ref g, ref r);
                nv12[row + x + 1] = Luma(bgrx, first + 4, ref b, ref g, ref r);
                nv12[row + width + x] = Luma(bgrx, second, ref b, ref g, ref r);
                nv12[row + width + x + 1] = Luma(bgrx, second + 4, ref b, ref g, ref r);
                nv12[uv++] = (byte)(128 + ((7196*b - 5547*g - 1649*r + 32768) >> 16));
                nv12[uv++] = (byte)(128 + ((7196*r - 6536*g - 660*b + 32768) >> 16));
            }
        }
    }

    [MethodImpl(MethodImplOptions.AggressiveInlining)]
    private static byte Luma(ReadOnlySpan<byte> src, int i, ref int b, ref int g, ref int r)
    {
        int blue = src[i], green = src[i + 1], red = src[i + 2];
        b += blue;
        g += green;
        r += red;
        return (byte)(16 + ((2991*red + 10064*green + 1016*blue + 8192) >> 14));
    }

    // MFVideoFormat_H264 and MFVideoFormat_HEVC carry frame-aligned Annex B data.
    // Accept either three- or four-byte start codes and omit trailing_zero_8bits.
    private static bool Next(ref ReadOnlySpan<byte> data, out ReadOnlySpan<byte> nal)
    {
        int start = data.IndexOf("\0\0\u0001"u8);
        if (start < 0)
        {
            nal = default;
            return false;
        }
        if (data[..start].ContainsAnyExcept((byte)0))
            throw new InvalidDataException("Expected Annex B video.");
        data = data[(start + 3)..];
        int end = data.IndexOf("\0\0\u0001"u8);
        if (end < 0) end = data.Length;
        nal = data[..end].TrimEnd((byte)0);
        data = data[end..];
        if (nal.IsEmpty || (nal[0] & 128) != 0) throw new InvalidDataException("Invalid NAL header.");
        return true;
    }

    private static int Type(ReadOnlySpan<byte> nal, bool hevc) => hevc ? (nal[0] >> 1) & 63 : nal[0] & 31;
    private static bool RandomAccess(int type, bool hevc) => hevc ? type is >= 16 and <= 21 : type == 5;

    internal static bool IsKeyFrame(ReadOnlySpan<byte> data, bool hevc)
    {
        while (Next(ref data, out var nal))
            if (RandomAccess(Type(nal, hevc), hevc)) return true;
        return false;
    }

    private static byte[] Parameter(ReadOnlySpan<byte> nal)
    {
        if (nal.Length > 65536) throw new InvalidDataException("Oversized parameter set.");
        return [0, 0, 0, 1, ..nal];
    }

    // The Windows media type may carry the parameter sets separately from the sample.
    // Prefer in-band parameter sets on every frame, including after a driver restart.
    private (bool video, bool key, bool complete) Inspect(ReadOnlySpan<byte> data)
    {
        bool video = false, key = false, hasVps = !hevc, hasSps = false, hasPps = false;
        int count = 0;
        while (Next(ref data, out var nal))
        {
            if (++count > 2048 || hevc && nal.Length < 2)
                throw new InvalidDataException("Invalid encoded frame.");
            int type = Type(nal, hevc);
            if (hevc && type == 32) { vps = Parameter(nal); hasVps = true; }
            if (type == (hevc ? 33 : 7)) { sps = Parameter(nal); hasSps = true; }
            if (type == (hevc ? 34 : 8)) { pps = Parameter(nal); hasPps = true; }
            if (hevc ? type <= 31 : type is >= 1 and <= 5) video = true;
            if (RandomAccess(type, hevc)) key = true;
        }
        return (video, key, hasVps && hasSps && hasPps);
    }

    internal void Header(ReadOnlySpan<byte> data)
    {
        // A non-Annex-B private header is usable only if the frames contain parameter sets.
        if (data.StartsWith("\0\0\u0001"u8) || data.StartsWith("\0\0\0\u0001"u8))
            Inspect(data);
    }

    internal byte[] Package(byte[] data, out bool keyFrame)
    {
        var (video, key, complete) = Inspect(data);
        keyFrame = key;
        if (!video) throw new InvalidDataException("Video sample is missing a coded picture.");
        if (!key || complete) return data;
        if ((hevc && vps == null) || sps == null || pps == null)
            throw new InvalidDataException("Video keyframe is missing codec parameters.");
        return [..vps ?? [], ..sps, ..pps, ..data];
    }
}
