using System.Net;
using System.Security.Cryptography;
using static System.Buffers.Binary.BinaryPrimitives;
using QRCoder;

namespace UltimateRemote;

// Only the digest of the one-use bearer ticket is retained on the host.
// All QR bytes are created locally. No HTTP URL, DNS name or private key is encoded.
internal sealed class QrInvite : IDisposable
{
    internal const int TicketSize = 32;
    internal const int PixelsPerModule = 7;
    private readonly byte[] digest;
    private bool consumed;

    public QrInvite(IPAddress address, int port, string serverPin, out string payload)
    {
        byte[] ip = address.GetAddressBytes();
        if (IPAddress.IsLoopback(address) || address.IsIPv4MappedToIPv6 ||
            address.Equals(IPAddress.Any) || address.Equals(IPAddress.IPv6Any) ||
            address.IsIPv6Multicast || address.IsIPv6LinkLocal ||
            (ip.Length == 4 && (ip[0] == 0 || ip[0] >= 224 || ip[0] == 169 && ip[1] == 254)) ||
            port is < 1024 or > 65535)
            throw new ArgumentException("Choose a reachable LAN or VPN interface and port.");
        var pin = Convert.FromHexString(serverPin);
        if (pin.Length != 32) throw new ArgumentException("Invalid host fingerprint.");
        byte[] raw = new byte[1 + ip.Length + 2 + 8 + 32 + TicketSize];
        raw[0] = (byte)ip.Length;
        ip.CopyTo(raw, 1);
        WriteUInt16BigEndian(raw.AsSpan(1 + ip.Length), (ushort)port);
        WriteInt64BigEndian(raw.AsSpan(3 + ip.Length), DateTimeOffset.UtcNow.ToUnixTimeSeconds() + 90);
        pin.CopyTo(raw, 11 + ip.Length);
        Span<byte> token = raw.AsSpan(raw.Length - TicketSize);
        RandomNumberGenerator.Fill(token);
        digest = SHA256.HashData(token);
        payload = "urpc:1:" + Convert.ToBase64String(raw).TrimEnd('=').Replace('+','-').Replace('/','_');
        CryptographicOperations.ZeroMemory(raw);
    }

    // Serialized by the host's session lock, before any approval UI is posted.
    public bool Claim(ReadOnlySpan<byte> ticket)
    {
        if (consumed || ticket.Length != TicketSize ||
            !CryptographicOperations.FixedTimeEquals(SHA256.HashData(ticket), digest)) return false;
        Dispose();
        return true;
    }
    public void Dispose()
    {
        consumed = true;
        CryptographicOperations.ZeroMemory(digest);
    }
    public static byte[] Png(string payload)
    {
        using var qr = QRCodeGenerator.GenerateQrCode(payload, QRCodeGenerator.ECCLevel.Q);
        using var code = new PngByteQRCode(qr);
        return code.GetGraphic(PixelsPerModule);
    }
}
