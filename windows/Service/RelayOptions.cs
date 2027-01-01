using System.Globalization;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;

namespace UltimateRemote.Relay;

internal sealed record RelayOptions(IPAddress ListenAddress, int PublicPort, int DesktopPort)
{
    internal static RelayOptions Parse(string[] args)
    {
        var settings = new Dictionary<string, string>(StringComparer.Ordinal);
        for (int i = 0; i < args.Length; i += 2)
        {
            if (i + 1 >= args.Length || args[i] is not ("--listen" or "--port" or "--desktop-port") ||
                !settings.TryAdd(args[i], args[i + 1]))
                throw new ArgumentException("Invalid or duplicate option.");
        }

        if (!settings.TryGetValue("--listen", out var value) || !IPAddress.TryParse(value, out var address) ||
            address.IsIPv4MappedToIPv6 || !IsLanOrVpn(address) ||
            address.AddressFamily == AddressFamily.InterNetwork && address.ToString() != value)
            throw new ArgumentException("Select one LAN or VPN interface address.");
        int tcpPort = Port(settings.GetValueOrDefault("--port", "47381"));
        int localPort = Port(settings.GetValueOrDefault("--desktop-port", "47382"));
        if (tcpPort == localPort) throw new ArgumentException("Use separate relay and desktop ports.");
        return new(address, tcpPort, localPort);
    }

    private static int Port(string value) =>
        int.TryParse(value, NumberStyles.None, CultureInfo.InvariantCulture, out var port) && port is >= 1024 and <= 65535
            ? port : throw new ArgumentException("Expected a TCP port in 1024–65535.");

    private static bool IsLanOrVpn(IPAddress address)
    {
        byte[] b = address.GetAddressBytes();
        return address.AddressFamily switch
        {
            // RFC 1918 private networks, plus RFC 6598 shared address space used by mesh VPNs.
            AddressFamily.InterNetwork => b[0] == 10 || (b[0] == 172 && b[1] is >= 16 and <= 31) ||
                (b[0] == 192 && b[1] == 168) || (b[0] == 100 && b[1] is >= 64 and <= 127),
            AddressFamily.InterNetworkV6 => (b[0] & 0xFE) == 0xFC, // RFC 4193 unique local
            _ => false
        };
    }

    internal void ValidateInterface()
    {
        if (!NetworkInterface.GetAllNetworkInterfaces()
            .Where(net => net.OperationalStatus == OperationalStatus.Up)
            .SelectMany(net => net.GetIPProperties().UnicastAddresses)
            .Any(ip => ListenAddress.Equals(ip.Address)))
            throw new ArgumentException("The selected interface is unavailable.");
    }
}
