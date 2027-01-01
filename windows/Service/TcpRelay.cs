using System.Net;
using System.Net.Sockets;

namespace UltimateRemote.Relay;

// This process never terminates TLS. It forwards opaque bytes to exactly one
// configured loopback endpoint. No input, pairing, credentials or UI here.
internal sealed class TcpRelay(RelayOptions options, Action<string> status)
{
    internal const int Limit = 8;
    private const int BufferSize = 16 * 1024;
    private readonly TcpListener listener = new(options.ListenAddress, options.PublicPort);
    internal int BoundPort => ((IPEndPoint)listener.LocalEndpoint).Port;

    internal Task Start(CancellationToken token)
    {
        token.ThrowIfCancellationRequested();
        listener.ExclusiveAddressUse = true;
        if (options.ListenAddress.AddressFamily == AddressFamily.InterNetworkV6)
            listener.Server.DualMode = false;
        listener.Start(Limit);
        status("Listening.");
        return Accept(token);
    }

    private async Task Accept(CancellationToken token)
    {
        using var lifetime = CancellationTokenSource.CreateLinkedTokenSource(token);
        var connections = new List<Task>(Limit);
        try
        {
            while (!lifetime.IsCancellationRequested)
            {
                TcpClient incoming = await listener.AcceptTcpClientAsync(lifetime.Token).ConfigureAwait(false);
                connections.RemoveAll(connection => connection.IsCompletedSuccessfully);
                if (connections.Count >= Limit) { incoming.Dispose(); continue; }
                connections.Add(Bridge(incoming, lifetime.Token));
            }
        }
        catch (OperationCanceledException) when (lifetime.IsCancellationRequested) { }
        catch (SocketException) when (lifetime.IsCancellationRequested) { }
        finally
        {
            listener.Stop();
            lifetime.Cancel();
            await Task.WhenAll(connections).ConfigureAwait(false);
        }
    }

    private async Task Bridge(TcpClient remote, CancellationToken token)
    {
        using var client = remote;
        using var local = new TcpClient(AddressFamily.InterNetwork);
        using var lease = CancellationTokenSource.CreateLinkedTokenSource(token);
        try
        {
            local.NoDelay = client.NoDelay = true;
            lease.CancelAfter(1500);
            await local.ConnectAsync(IPAddress.Loopback, options.DesktopPort, lease.Token).ConfigureAwait(false);
            using NetworkStream desktop = local.GetStream();
            using NetworkStream network = client.GetStream();

            // Local readiness marker only. Never send client bytes to a random
            // process occupying the desktop port before checking its response.
            byte[] marker = new byte[8];
            await desktop.ReadExactlyAsync(marker, lease.Token).ConfigureAwait(false);
            if (!marker.AsSpan().SequenceEqual("UR-LINK1"u8)) return;

            lease.CancelAfter(10_000);
            Task up = Copy(network, desktop, lease);
            Task down = Copy(desktop, network, lease);
            await Task.WhenAny(up, down).ConfigureAwait(false);
            lease.Cancel();
            await Task.WhenAll(up, down).ConfigureAwait(false);
        }
        catch (Exception ex) when (ex is IOException or SocketException or OperationCanceledException or InvalidOperationException)
        {
            // Expected on disconnect, listener shutdown, missing agent or timeout.
        }
    }

    private static async Task Copy(NetworkStream from, NetworkStream to, CancellationTokenSource lease)
    {
        byte[] buffer = new byte[BufferSize];
        while (true)
        {
            int read = await from.ReadAsync(buffer, lease.Token).ConfigureAwait(false);
            if (read == 0) return;
            await to.WriteAsync(buffer.AsMemory(0, read), lease.Token).ConfigureAwait(false);
            // Permit the foreground 90-second approval prompt. The endpoint
            // enforces the much shorter authenticated input heartbeat deadline.
            lease.CancelAfter(100_000);
        }
    }
}
