using System.Net;
using System.Net.Sockets;
using UltimateRemote.Relay;

int assertions = 0;
void Check(bool ok, string description)
{
    if (!ok) throw new Exception(description);
    assertions++;
}

foreach (string spec in new[]
{
    "", "--listen", "--listen localhost", "--listen 10.1", "--listen 0.0.0.0", "--listen ::",
    "--listen 127.0.0.1", "--listen ::1", "--listen ::ffff:10.1.1.1", "--listen 1.1.1.1",
    "--listen 192.168.10.1 --port 0", "--listen 10.1.1.1 --port 70000",
    "--listen 10.1.1.1 --desktop-port 47381", "--listen 192.168.0.1 --listen 192.168.0.2",
    "--listen 192.168.0.1 --destination 192.168.0.2"
})
{
    try { RelayOptions.Parse(spec.Split(' ', StringSplitOptions.RemoveEmptyEntries)); }
    catch (ArgumentException) { assertions++; continue; }
    throw new Exception("Invalid relay configuration accepted.");
}

foreach (string address in new[] { "10.1.1.1", "192.168.50.10", "172.20.1.1", "100.64.5.1", "fd00::f" })
{
    var config = RelayOptions.Parse(["--listen", address]);
    Check(config.ListenAddress.Equals(IPAddress.Parse(address)) &&
        config.PublicPort == 47381 && config.DesktopPort == 47382, "Default ports or interface");
}

using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(15));
using var lifetime = CancellationTokenSource.CreateLinkedTokenSource(timeout.Token);
CancellationToken token = timeout.Token;
using var desktop = new TcpListener(IPAddress.Loopback, 0);
desktop.Start();
int desktopPort = ((IPEndPoint)desktop.LocalEndpoint).Port;
// Tests use loopback and an ephemeral port. Production validates the explicit
// interface choice in the service before constructing the relay.
var relay = new TcpRelay(new(IPAddress.Loopback, 0, desktopPort), _ => { });
Task server = relay.Start(lifetime.Token);
async Task<TcpClient> Client()
{
    TcpClient client = new(AddressFamily.InterNetwork);
    await client.ConnectAsync(IPAddress.Loopback, relay.BoundPort, token);
    return client;
}
async Task<bool> IsClosed(TcpClient client)
{
    try { return await client.GetStream().ReadAsync(new byte[1], token) == 0; }
    catch (Exception ex) when (ex is IOException or SocketException or InvalidOperationException) { return true; }
}
async Task VerifyTransfer(TcpClient source, TcpClient destination, int size)
{
    byte[] sent = new byte[size], received = new byte[size];
    new Random(size).NextBytes(sent);
    var writing = source.GetStream().WriteAsync(sent, token);
    await destination.GetStream().ReadExactlyAsync(received, token);
    await writing;
    Check(sent.SequenceEqual(received), "Opaque relay bytes changed.");
}

using (var outside = await Client())
using (var inside = await desktop.AcceptTcpClientAsync(token))
{
    await outside.GetStream().WriteAsync("no-payload-before-marker"u8.ToArray(), token);
    await inside.GetStream().WriteAsync("INCORREC"u8.ToArray(), token);
    Check(await IsClosed(inside), "Wrong marker must not receive payload");
    Check(await IsClosed(outside), "Wrong marker must close the client");
}
using (var outside = await Client())
using (var inside = await desktop.AcceptTcpClientAsync(token))
{
    await inside.GetStream().WriteAsync("UR-L"u8.ToArray(), token);
    await inside.GetStream().WriteAsync("INK1"u8.ToArray(), token);
    await Task.WhenAll(VerifyTransfer(outside, inside, 30011), VerifyTransfer(inside, outside, 1048576));
}
using (var outside = await Client())
using (var inside = await desktop.AcceptTcpClientAsync(token))
    Check(await IsClosed(outside), "Unresponsive desktop must time out");
desktop.Stop();
using (var outside = await Client())
    Check(await IsClosed(outside), "No agent must close the connection");
using var second = new TcpListener(IPAddress.Loopback, desktopPort);
second.Start();
var pending = new List<TcpClient>();
for (int i = 0; i < TcpRelay.Limit; i++)
{
    pending.Add(await Client());
    var agent = await second.AcceptTcpClientAsync(token);
    pending.Add(agent);
    await agent.GetStream().WriteAsync("UR-LINK1"u8.ToArray(), token);
}
using (var outside = await Client())
    Check(await IsClosed(outside), "Too many clients must be rejected");
lifetime.Cancel();
await server.WaitAsync(TimeSpan.FromSeconds(3));
foreach (var socket in pending)
{
    Check(await IsClosed(socket), "Service stop must close both sockets");
    socket.Dispose();
}
Console.WriteLine($"{assertions} relay checks passed.");
