using System.Drawing;
using static System.Buffers.Binary.BinaryPrimitives;
using static UltimateRemote.Frame;

namespace UltimateRemote;

// Screen data never grants a control lease. One outstanding request per stream.
internal readonly record struct PreviewJob(Guid Stream, int Revision, Rectangle Display,
    float X, float Y, float W, float H, int MaxW, int MaxH, int Codec, int Fps, int Kbps, bool Radio)
{
    internal const int MaxImageBytes = 1048576 - 32;
    public string? FfmpegPath { get; init; }
    public string MonitorKey { get; init; } = "";
    public bool GdiOnly { get; init; }

    // Only the desktop operator chooses the capture backend. The wire format
    // and permission checks are shared by modern, Bluetooth and legacy paths.
    internal PreviewJob ForCapture(string monitorKey, bool compatibility) => this with
    {
        MonitorKey = monitorKey,
        GdiOnly = compatibility,
        FfmpegPath = compatibility ? null : FfmpegPath,
        Codec = compatibility ? 0 : Codec,
        Fps = compatibility ? Math.Min(Fps, 15) : Fps
    };

    internal static PreviewJob Parse(Guid stream, int revision, Rectangle display,
        byte[] b, bool video, bool radio, bool hardware, string? ffmpegPath = null)
    {
        Require(b.Length == (video ? 32 : 24));
        float x = ReadSingleBigEndian(b), y = ReadSingleBigEndian(b.AsSpan(4)),
            w = ReadSingleBigEndian(b.AsSpan(8)), h = ReadSingleBigEndian(b.AsSpan(12));
        int mw = ReadInt32BigEndian(b.AsSpan(16)), mh = ReadInt32BigEndian(b.AsSpan(20));
        Require(x >= 0 && y >= 0 && w > 0 && h > 0 && x+w <= 1.00001f && y+h <= 1.00001f &&
            mw is >= 1 and <= 2048 && mh is >= 1 and <= 2048);
        int codec=0, fps=10, rate=4000;
        if (video)
        {
            codec=b[24]; fps=b[25]; rate=ReadInt32BigEndian(b.AsSpan(28));
            Require(codec <= 2 && fps is >= 5 and <= 120 && rate is >= 500 and <= 40000 && b[26]==0 && b[27]==0);
        }
        // This path comes only from the desktop operator, never from a preview packet.
        bool software = !string.IsNullOrWhiteSpace(ffmpegPath);
        if (radio || (!hardware && !software)) codec=0;
        if (software) fps=Math.Min(fps,30);
        if (codec==0) fps=Math.Min(fps,15);
        int limit=radio?512:2048;
        return new(stream, revision, display, x, y, w, h, Math.Min(mw,limit), Math.Min(mh,limit),
            codec, radio?3:fps, radio?384:rate, radio)
            { FfmpegPath = codec != 0 && software ? ffmpegPath : null };
    }
    internal byte[] Packet(int width,int height,int codec,bool key,bool wgc,int actualFps,int serial,byte[] data)
    {
        Require(data.Length is > 0 and <= MaxImageBytes);
        var b = new byte[32+data.Length];
        WriteSingleBigEndian(b,X); WriteSingleBigEndian(b.AsSpan(4),Y);
        WriteSingleBigEndian(b.AsSpan(8),W); WriteSingleBigEndian(b.AsSpan(12),H);
        WriteInt32BigEndian(b.AsSpan(16),Revision);
        WriteUInt16BigEndian(b.AsSpan(20),(ushort)width); WriteUInt16BigEndian(b.AsSpan(22),(ushort)height);
        b[24]=(byte)codec; b[25]=(byte)(key?1:0); b[26]=(byte)(wgc?1:0); b[27]=(byte)actualFps;
        WriteInt32BigEndian(b.AsSpan(28),serial);
        data.CopyTo(b,32);
        return b;
    }
}
internal readonly record struct PreviewResult(byte Kind, byte[] Body)
{
    public static PreviewResult Wait => new(133,[]);
    public static PreviewResult Unavailable => new(132,[]);
}
