using System.Buffers.Binary;
using System.IO;
using System.Text;
using static System.Buffers.Binary.BinaryPrimitives;

namespace UltimateRemote;

// UR/1. Length includes the CRC, excludes the length word. All numbers are big endian.
internal readonly record struct Frame(byte Kind, Guid Session, long Seq, long Time, byte[] Body)
{
    internal static readonly UTF8Encoding Utf8 = new(false, true);
    internal const int Limit = 8192;
    private static readonly uint[] Table = Enumerable.Range(0, 256).Select(i => {
        uint crc = (uint)i;
        for (int j = 0; j < 8; j++)
            crc = (crc >> 1) ^ ((crc & 1) == 1 ? 0xedb88320u : 0u);
        return crc;
    }).ToArray();

    private static uint Crc(ReadOnlySpan<byte> bytes)
    {
        uint crc = uint.MaxValue;
        foreach (byte value in bytes) crc = Table[(byte)(crc ^ value)] ^ (crc >> 8);
        return ~crc;
    }

    internal byte[] Encode()
    {
        byte[] bytes = new byte[44 + Body.Length];
        WriteInt32BigEndian(bytes, bytes.Length - 4);
        Span<byte> p = bytes.AsSpan(4);
        WriteInt32BigEndian(p, 0x55520100 | Kind);
        Session.TryWriteBytes(p[4..20], bigEndian: true, out _);
        WriteInt64BigEndian(p[20..], Seq);
        WriteInt64BigEndian(p[28..], Time);
        Body.CopyTo(p[36..]);
        WriteUInt32BigEndian(p[^4..], Crc(p[..^4]));
        return bytes;
    }

    internal static async Task<Frame> Read(Stream s, CancellationToken token)
    {
        var prefix = new byte[4];
        await s.ReadExactlyAsync(prefix, token);
        int size = ReadInt32BigEndian(prefix);
        Require(size is >= 40 and <= 40 + Limit);
        var b = new byte[size];
        await s.ReadExactlyAsync(b, token);
        Require((ReadInt32BigEndian(b) >> 8) == 0x555201 &&
                Crc(b.AsSpan(0, size - 4)) == ReadUInt32BigEndian(b.AsSpan(size - 4)));
        return new Frame(b[3], new Guid(b.AsSpan(4,16), bigEndian: true),
            ReadInt64BigEndian(b.AsSpan(20)), ReadInt64BigEndian(b.AsSpan(28)), b[36..^4]);
    }
    internal static void Require(bool ok) { if (!ok) throw new InvalidDataException("Invalid control frame."); }
}

// One sequence space per controller, shared by both paths. Only new, fresh input renews the lease.
internal sealed class SequenceGate(long started)
{
    public long Last { get; private set; } = started;
    public long Sequence { get; private set; }
    private long offset = long.MaxValue, lastClientTime;
    public bool Expired(long now) => now - Last >= 3000;

    public bool Accept(long seq, long clientMs, long now)
    {
        Frame.Require(!Expired(now) && seq > 0 && clientMs >= 0);
        if (seq <= Sequence) return false;
        Frame.Require(seq == Sequence + 1 && clientMs >= lastClientTime);
        long delta = checked(now - clientMs);
        offset = Math.Min(offset, delta);
        Frame.Require(checked(delta - offset) <= 750);
        Last = now;
        lastClientTime = clientMs;
        Sequence = seq;
        return true;
    }
}
