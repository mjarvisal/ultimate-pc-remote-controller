using System.IO;
using System.Net;
using System.Net.Security;
using System.Net.Sockets;
using System.Security.Authentication;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Threading.Channels;
using static System.Buffers.Binary.BinaryPrimitives;
using static UltimateRemote.Frame;

namespace UltimateRemote;

internal sealed record ClientInfo(string Fingerprint, int Priority, bool DesktopOwner,
    string Paths, string GamepadStatus);

internal sealed partial class Host(DesktopInput input, Func<long>? pairingClock = null) : IDisposable
{
    private readonly object gate = new();
    private readonly Identity identity = new();
    private const int ClientLimit = 4;
    // Two control links per phone, plus the independent media sockets and handshake headroom.
    private readonly SemaphoreSlim capacity = new(16);
    private CancellationTokenSource? lifetime;
    private TcpListener? tcp;
    private BluetoothServer? bluetooth;
    // Arrival order is stable. A second path never participates in the election.
    private readonly List<Session> clients = [];
    private Session? desktop;
    private bool localApproval;
    private long pairUntil;
    private long PairTime => pairingClock?.Invoke() ?? Now;
    private QrInvite? qr;
    private PathState? claimingPath;
    public int PairingId { get { lock (gate) return invitation; } }
    public event Func<string,string,int,Task<bool>>? QrApproval;
    private int invitation;
    private bool pending;
    private bool allowPreview, hint;
    private GamepadMode gamepadOutput;
    internal static long Now => Environment.TickCount64;
    internal static string Hash(X509Certificate2 c) =>
        Convert.ToHexString(SHA256.HashData(c.PublicKey.ExportSubjectPublicKeyInfo()));
    public string Fingerprint => Hash(identity.Certificate)[..24];
    public event Action<string>? Status;
    public event Action<bool>? ConnectionChanged;
    public event Func<string,string,Task<string?>>? Pairing;
    public IReadOnlyList<Peer> Peers { get { lock (gate) return identity.List(); } }
    public bool RelayMode { get; set; }
    public bool AllowPreview { get { lock (gate) return allowPreview; } set { lock (gate) allowPreview = value; } }
    public GamepadMode GamepadOutput
    {
        get { lock (gate) return gamepadOutput; }
        set
        {
            lock (gate)
            {
                if (lifetime != null) throw new InvalidOperationException("Stop listening before changing gamepad output.");
                if (!Enum.IsDefined(value)) throw new ArgumentOutOfRangeException(nameof(value));
                gamepadOutput = value;
            }
        }
    }

    public IReadOnlyList<ClientInfo> Clients
    {
        get
        {
            lock (gate) return clients.Select(s => new ClientInfo(s.Peer, s.Priority, s == desktop,
                s.Routes, gamepadOutput == GamepadMode.Windows && s != desktop
                    ? "Owner only" : gamepadOutput == GamepadMode.Off ? "Off" : s.Pad.Status)).ToArray();
        }
    }

    public void SetPriority(string fingerprint, int priority)
    {
        if (priority is < 0 or > 100) throw new ArgumentOutOfRangeException(nameof(priority));
        lock (gate)
        {
            if (!Known(fingerprint)) throw new InvalidOperationException("This phone is no longer paired.");
            identity.SetPriority(fingerprint,priority);
            if (Find(fingerprint) is { } s)
            {
                s.Priority = priority;
                ElectDesktop();
            }
        }
    }

    // Local dialogs must not be approved using remote desktop inputs.
    public bool LocalApproval
    {
        get { lock (gate) return localApproval; }
        set { lock (gate) { localApproval = value; ElectDesktop(); } }
    }

    private Session? Find(string peer) => clients.Find(s => s.Peer == peer);

    private sealed class Session(Guid id, string peer, int priority, DesktopInput shared)
    {
        public readonly Guid Id = id;
        public readonly string Peer = peer;
        public int Priority = priority;
        public readonly Gamepad Pad = new(shared);
        public string Routes => Paths.Count == 2 ? "TCP + Bluetooth" : Paths[0].Radio ? "Bluetooth" : "TCP";
        public readonly List<PathState> Paths = [];
        public readonly SequenceGate Clock = new(Now);
        public bool PreviewBusy, Modern;
        public PathState? Video;
        public int TouchVersion;
        public long FocusClick;
        public Guid FocusOwner = Guid.NewGuid();
        public long LastPreview;
        public long RateStart = Now;
        public int Count;
    }

    private sealed class PathState(CancellationToken token, bool radio)
    {
        public readonly bool Radio = radio;
        public readonly Guid StreamId = Guid.NewGuid();
        public Task Writer = Task.CompletedTask;
        public long Sent;
        public readonly CancellationTokenSource Stop = CancellationTokenSource.CreateLinkedTokenSource(token);
        public Task Cancellation = Task.CompletedTask;
        public readonly Channel<(byte Kind, byte[] Body)> Queue =
            Channel.CreateBounded<(byte,byte[])>(16);
        public void Send(byte kind, byte[] body)
        {
            if (!Queue.Writer.TryWrite((kind, body))) Stop.Cancel();
        }
    }

    public void Revoke(string fingerprint)
    {
        lock (gate)
        {
            identity.Store(fingerprint, null);
            if (Find(fingerprint) is { } revoked) Drop(revoked);
        }
    }
    private void ClearInvitation()
    {
        qr?.Dispose();
        qr = null;
        pending = false;
        pairUntil = 0;
        claimingPath = null;
    }
    private void BeginPairing(QrInvite? code)
    {
        if (lifetime == null) throw new InvalidOperationException("Start the listener first.");
        if (pending) throw new InvalidOperationException("Finish the current pairing first.");
        if (clients.Count >= ClientLimit) throw new InvalidOperationException("Four phones are already connected.");
        ClearInvitation();
        invitation++;
        qr = code;
        pairUntil = PairTime + 90_000;
        ElectDesktop();
    }
    public void OpenPairing() { lock (gate) BeginPairing(null); }
    public string OpenQrPairing(string address, int port)
    {
        lock (gate)
        {
            if (lifetime == null || tcp == null) throw new InvalidOperationException("Start the listener first.");
            var ip = IPAddress.Parse(address);
            if (!RelayMode && !tcp.LocalEndpoint.Equals(new IPEndPoint(ip, port)))
                throw new InvalidOperationException("The selected endpoint does not match the listener.");
            var code = new QrInvite(ip, port, Hash(identity.Certificate), out var payload);
            try { BeginPairing(code); }
            catch { code.Dispose(); throw; }
            return payload;
        }
    }
    public void CancelQrPairing() { lock (gate) if (qr != null) CancelPairing(); }
    public void CancelPairing()
    {
        lock (gate)
        {
            if (pairUntil == 0) return;
            invitation++;
            if (claimingPath is { } path) path.Cancellation = path.Stop.CancelAsync();
            ClearInvitation();
            ElectDesktop();
        }
    }
    // An automation provider can return after the controller disconnected
    // or a newer click already moved focus. Send the one-bit hint only if
    // both the controller and the input context are still current.
    internal (Guid Owner, long Click) FocusContext
    {
        get { lock (gate) return desktop is { } s ? (s.FocusOwner, s.FocusClick) : default; }
    }

    public void Hint(bool show) => TryHint(FocusContext, show);

    internal void DisableHints()
    {
        lock (gate) if (hint) Hint(false);
    }

    internal bool TryHint((Guid Owner, long Click) context, bool show)
    {
        lock (gate)
        {
            if (desktop is not { } s || context != (s.FocusOwner, s.FocusClick)) return false;
            bool queued = false;
            foreach (var p in s.Paths)
                if (p.Queue.Reader.Count < 8)
                    queued |= p.Queue.Writer.TryWrite((130, [(byte)(show ? 1 : 0)]));
            // Optional hints must not close a path or displace input heartbeats.
            hint = show && queued;
            return queued;
        }
    }
    public void Start(string bindAddress, int port, bool bluetooth)
    {
        lock (gate)
        {
            if (lifetime != null) throw new InvalidOperationException("Already listening.");
            var address = IPAddress.Parse(bindAddress);
            if (RelayMode && !IPAddress.Loopback.Equals(address))
                throw new InvalidOperationException("The service adapter requires IPv4 loopback.");
            tcp = new TcpListener(address, port) { ExclusiveAddressUse = true };
            tcp.Start(8);
            lifetime = new CancellationTokenSource();
            var token = lifetime.Token;
            var listener = tcp;
            _ = Task.Run(() => Listen(listener, token));
            _ = Task.Run(() => Watch(token));
            if (bluetooth)
            {
                var radio = this.bluetooth = new BluetoothServer();
                _ = Task.Run(async () => {
                    try {
                        await radio.Start(stream => Accept(stream, true, token), token);
                        if (!token.IsCancellationRequested) Status?.Invoke("Bluetooth ready");
                    } catch (Exception ex) when (!token.IsCancellationRequested) {
                        Status?.Invoke("Bluetooth unavailable · " + ex.Message);
                    } catch (Exception) when (token.IsCancellationRequested) { }
                });
            }
        }
    }
    private async Task Listen(TcpListener server, CancellationToken token)
    {
        try {
            while (!token.IsCancellationRequested)
            {
                var client = await server.AcceptTcpClientAsync(token);
                client.NoDelay = true;
                Accept(client.GetStream(), false, token);
            }
        } catch (Exception ex) {
            if (!token.IsCancellationRequested) Status?.Invoke("Listener stopped · " + ex.Message);
        }
    }
    private void Accept(Stream raw, bool radio, CancellationToken token)
    {
        if (token.IsCancellationRequested || !capacity.Wait(0)) { raw.Dispose(); return; }
        _ = Task.Run(async () => {
            var path = new PathState(token, radio);
            try {
                using var close = path.Stop.Token.Register(() => { try { raw.Dispose(); } catch { } });
                if (!radio && RelayMode)
                    await raw.WriteAsync("UR-LINK1"u8.ToArray(), path.Stop.Token);
                using var tls = new SslStream(raw, false);
                await Run(tls, path);
            } catch (Exception ex) {
                if (!path.Stop.IsCancellationRequested && ex is not EndOfStreamException)
                    Status?.Invoke(ex is AuthenticationException ? "TLS authentication failed" : "Path closed · " + ex.Message);
            } finally {
                lock (gate) {
                    if (clients.Find(c => c.Paths.Contains(path)) is { } s)
                    {
                        s.Paths.Remove(path);
                        if (!path.Radio && s.Video is { } video) video.Cancellation = video.Stop.CancelAsync();
                        if (s.Paths.Count == 0) Drop(s);
                        else Status?.Invoke($"One path remains active · {s.Routes}");
                    }
                    path.Stop.Cancel();
                }
                try { raw.Dispose(); } catch { }
                await Task.WhenAll(path.Writer, path.Cancellation).ConfigureAwait(false);
                path.Stop.Dispose();
                capacity.Release();
            }
        });
    }

    private bool Known(string peer) => identity.List().Any(x => x.Fingerprint == peer);
    private async Task Run(SslStream tls, PathState path)
    {
        var token = path.Stop.Token;
        path.Stop.CancelAfter(10000);
        await tls.AuthenticateAsServerAsync(new SslServerAuthenticationOptions {
            ServerCertificate = identity.Certificate,
            ClientCertificateRequired = true,
            EnabledSslProtocols = SslProtocols.Tls13,
            AllowTlsResume = false,
            CertificateRevocationCheckMode = X509RevocationMode.NoCheck,
            // TLS verifies possession. We authorize the peer's full SPKI digest here and again at admission.
            RemoteCertificateValidationCallback = (_, cert, _, _) => {
                if (cert is not X509Certificate2 c) return false;
                using var pub = c.GetECDsaPublicKey();
                if (pub?.KeySize != 256) return false;
                lock (gate) return !token.IsCancellationRequested && (Known(Hash(c)) || (!pending && PairTime < pairUntil));
            }
        }, token);
        var peer = Hash((X509Certificate2)tls.RemoteCertificate!);
        bool enroll, scan;
        int ticket;
        lock (gate) {
            token.ThrowIfCancellationRequested();
            ticket = invitation;
            // While another phone pairs, established peers can still join a
            // backup path or restart media without consuming its invitation.
            enroll = PairTime < pairUntil && Find(peer) == null;
            scan = enroll && qr != null;
            Require(enroll ? !pending && (!scan || !path.Radio) : Known(peer));
        }
        // One status octet inside TLS, then only framed messages.
        await tls.WriteAsync(new byte[]{(byte)(scan ? 3 : enroll ? 2 : 1)}, token);
        await tls.FlushAsync(token);
        path.Stop.CancelAfter(enroll ? 90000 : 5000);
        var hello = await Frame.Read(tls, token);
        if (!enroll && hello.Kind == 14)
        {
            Require(hello.Seq==0 && hello.Body.Length==0 && hello.Session!=Guid.Empty);
            await Media(tls,path,hello.Session,peer);
            return;
        }
        Require(hello.Kind == (scan ? 12 : 0) && hello.Seq == 0 && hello.Session != Guid.Empty);
        if (enroll)
        {
            int prefix = scan ? QrInvite.TicketSize : 8;
            Require(hello.Body.Length > prefix && hello.Body.Length <= 128);
            if (!scan) Require(Utf8.GetString(hello.Body, 0, prefix).All(char.IsAsciiDigit));
            string label = new string(Utf8.GetString(hello.Body, prefix, hello.Body.Length - prefix)
                .Where(c => char.IsLetterOrDigit(c) || " -_.".Contains(c)).Take(36).ToArray()).Trim();
            if (label.Length == 0) label = "Android";
            int remaining;
            lock (gate) {
                token.ThrowIfCancellationRequested();
                Require(!pending && ticket == invitation && PairTime < pairUntil && Find(peer) == null &&
                    clients.Count < ClientLimit && !clients.Any(c => c.Id == hello.Session));
                if (scan)
                {
                    bool valid = qr != null && qr.Claim(hello.Body.AsSpan(0, prefix));
                    CryptographicOperations.ZeroMemory(hello.Body.AsSpan(0, prefix));
                    Require(valid);
                }
                pending = true;
                claimingPath = path;
                remaining = (int)Math.Max(1, pairUntil - PairTime);
            }
            try {
                if (scan)
                {
                    bool allow = await (QrApproval?.Invoke(label, peer, ticket) ?? Task.FromResult(false))
                        .WaitAsync(TimeSpan.FromMilliseconds(remaining), token);
                    lock (gate) {
                        token.ThrowIfCancellationRequested();
                        Require(allow && ticket == invitation && PairTime < pairUntil);
                        path.Stop.CancelAfter((int)Math.Clamp(pairUntil - PairTime, 1, 5000));
                    }
                    // Require a live phone before recording trust. A cancelled scanner
                    // or abandoned request must never silently enroll a device.
                    await tls.WriteAsync(new Frame(134, hello.Session, ++path.Sent, Now, []).Encode(), token);
                    await tls.FlushAsync(token);
                    var ack = await Frame.Read(tls, token);
                    Require(ack.Kind == 13 && ack.Session == hello.Session && ack.Seq == 0 && ack.Body.Length == 0);
                }
                else
                {
                    var answer = await (Pairing?.Invoke(label, peer) ?? Task.FromResult<string?>(null))
                        .WaitAsync(TimeSpan.FromMilliseconds(remaining), token);
                    Require(answer != null && CryptographicOperations.FixedTimeEquals(
                        Utf8.GetBytes(answer), hello.Body.AsSpan(0, prefix)));
                }
                lock (gate) {
                    token.ThrowIfCancellationRequested();
                    Require(ticket == invitation && PairTime < pairUntil && clients.Count < ClientLimit &&
                        Find(peer) == null && !clients.Any(c => c.Id == hello.Session));
                    identity.Store(peer, label);
                }
            } finally {
                lock (gate) { if (ticket == invitation) { ClearInvitation(); ElectDesktop(); } }
            }
        } else Require(hello.Body.Length == 0);

        Session owner;
        lock (gate) {
            token.ThrowIfCancellationRequested();
            Require(Known(peer));
            var existing = Find(peer);
            if (existing == null)
            {
                Require(clients.Count < ClientLimit && !clients.Any(c => c.Id == hello.Session));
                owner = new Session(hello.Session, peer, identity.Priority(peer), input);
                clients.Add(owner);
            }
            else
            {
                owner = existing;
                Require(owner.Id == hello.Session && !owner.Paths.Any(p => p.Radio == path.Radio)
                        && !owner.Clock.Expired(Now));
            }
            path.Stop.CancelAfter(Timeout.Infinite);
            owner.Paths.Add(path);
            if (existing == null)
            {
                if (gamepadOutput == GamepadMode.Xbox360) owner.Pad.Start(gamepadOutput);
                ElectDesktop();
                if (clients.Count == 1) ConnectionChanged?.Invoke(true);
            }
            path.Send(128, []);
            if (hint && owner == desktop) path.Send(130,[1]);
            Status?.Invoke($"Connected · {owner.Routes} · {clients.Count}/{ClientLimit} phones");
        }
        path.Writer = WriteLoop(tls, path, owner);
        while (!token.IsCancellationRequested)
        {
            var f = await Frame.Read(tls, token);
            lock (gate) {
                token.ThrowIfCancellationRequested();
                Require(clients.Contains(owner) && f.Session == owner.Id);
                long now = Now;
                if (now - owner.RateStart >= 1000) { owner.Count = 0; owner.RateStart = now; }
                Require(++owner.Count <= 4000);
                if (f.Kind == 1 && f.Body.Length == 0) {
                    var echo = new byte[8]; WriteInt64BigEndian(echo, f.Time); path.Send(129, echo);
                }
                if (!owner.Clock.Accept(f.Seq, f.Time, now)) continue;
                try { Apply(owner, f); }
                catch { Drop(owner); throw; }
            }
        }
    }
    private static async Task WriteLoop(SslStream tls, PathState path, Session owner)
    {
        try {
            long seq = path.Sent;
            await foreach (var packet in path.Queue.Reader.ReadAllAsync(path.Stop.Token)) {
                var f = new Frame(packet.Kind, owner.Id, ++seq, Now, packet.Body);
                await tls.WriteAsync(f.Encode(), path.Stop.Token);
                await tls.FlushAsync(path.Stop.Token);
            }
        } catch { path.Stop.Cancel(); }
    }
    private void Apply(Session s, Frame f)
    {
        byte[] b = f.Body;
        int I(int pos) => ReadInt32BigEndian(b.AsSpan(pos));
        float F(int pos) => ReadSingleBigEndian(b.AsSpan(pos));
        float U(int pos) { float n = F(pos); Require(n is >= 0 and <= 1); return n; }
        // A non-owner still renews its own lease and drives its own
        // controller. It cannot reset another phone's keyboard or contacts.
        bool ownsDesktop = s == desktop;
        switch (f.Kind) {
            case 1 when b.Length == 0: break;
            case 2 when b.Length == 8: if (ownsDesktop) input.Move(I(0), I(4)); break;
            case 3 when b.Length == 2 && b[0] is >= 1 and <= 3 && b[1] < 2:
                if (!ownsDesktop) break;
                input.Button(b[0], b[1] == 1);
                if (b[0] == 1 && b[1] == 0) s.FocusClick++;
                break;
            case 4 when b.Length == 8: if (ownsDesktop) input.Wheel(I(0), I(4)); break;
            case 5 when b.Length > 0:
                if (ownsDesktop) input.Text(Utf8.GetString(b));
                else _ = Utf8.GetCharCount(b);
                break;
            case 6 when b.Length == 3 && b[2] < 2:
                if (ownsDesktop) input.Key(ReadUInt16BigEndian(b), b[2] == 1);
                break;
            case 7 when b.Length == 0:
                if (gamepadOutput == GamepadMode.Xbox360 || (gamepadOutput == GamepadMode.Windows && ownsDesktop))
                    s.Pad.Neutral();
                if (ownsDesktop) input.Reset();
                break;
            case 8 when b.Length is 14 or 18 && b[0] < 10 && b[1] < 4:
                // Old absolute coordinates cannot operate a newly reconfigured desktop.
                float tx = U(2), ty = U(6), pressure = U(10);
                if (ownsDesktop && allowPreview && s.TouchVersion==revision &&
                    (b.Length==18 ? I(14)==revision : !s.Modern))
                {
                    input.Touch(b[0], b[1], tx, ty, pressure);
                    if (b[1] == 2) s.FocusClick++;
                }
                break;
            case 9 when b.Length==24:
            case 15 when b.Length==32:
                Preview(s,f);
                break;
            case 10 when b.Length == 14 && b[0] < 5 && b[1] < 4:
                float px = U(2), py = U(6), intensity = U(10);
                if (!ownsDesktop) break;
                input.Pad(b[0],b[1],px,py,intensity);
                if (b[1] == 2) s.FocusClick++;
                break;
            case 11 when b.Length == 28:
                Require(I(0) is >= 0 and < 16384);
                for (int p = 4; p <= 16; p += 4) Require(F(p) is >= -1 and <= 1);
                float lt = U(20), rt = U(24);
                if (gamepadOutput == GamepadMode.Xbox360 ||
                    (gamepadOutput == GamepadMode.Windows && ownsDesktop)) {
                    var status = s.Pad.Update(I(0),F(4),F(8),F(12),F(16),lt,rt);
                    if (status != null) Status?.Invoke(status);
                }
                break;
            default: throw new InvalidDataException("Unknown command or invalid payload.");
        }
    }

    private async Task Watch(CancellationToken token)
    {
        using var timer = new PeriodicTimer(TimeSpan.FromMilliseconds(25));
        try {
            while (await timer.WaitForNextTickAsync(token)) {
                lock (gate) {
                    if (token.IsCancellationRequested) return;
                    if (pairUntil != 0 && PairTime >= pairUntil) CancelPairing();
                    var now = Now;
                    for (int i = clients.Count-1; i >= 0; --i)
                        if (clients[i].Clock.Expired(now))
                        {
                            Drop(clients[i]);
                            Status?.Invoke("Phone timed out · its inputs released");
                        }
                }
            }
        } catch (OperationCanceledException) { }
    }

    // Called only under gate. MaxBy keeps the first arrival on equal priority.
    private void ElectDesktop()
    {
        Session? next = localApproval || pairUntil != 0 || lifetime == null
            ? null : clients.MaxBy(s => s.Priority);
        if (desktop == next) return;
        if (desktop is { } old)
        {
            if (hint) Hint(false);
            if (gamepadOutput == GamepadMode.Windows) old.Pad.Reset();
            old.TouchVersion = 0;
            if (old.Video is { } video) video.Cancellation = video.Stop.CancelAsync();
            revision++;
            capture.Reset();
            try { input.Reset(); } catch { Status?.Invoke("Check held inputs locally"); }
        }
        hint = false;
        desktop = next;
        if (next != null)
        {
            next.FocusOwner = Guid.NewGuid(); // Invalidate delayed UIA queries even after A → B → A.
            next.TouchVersion = 0;
            if (gamepadOutput == GamepadMode.Windows) next.Pad.Start(gamepadOutput);
        }
    }

    private void Drop(Session old)
    {
        if (!clients.Remove(old)) return;
        if (old.Video is { } video) video.Cancellation = video.Stop.CancelAsync();
        foreach (var p in old.Paths) p.Cancellation = p.Stop.CancelAsync();
        ElectDesktop();
        if (gamepadOutput == GamepadMode.Xbox360) old.Pad.Reset();
        old.Pad.Dispose();
        if (clients.Count == 0) ConnectionChanged?.Invoke(false);
        else Status?.Invoke($"Connected · {clients.Count}/{ClientLimit} phones");
    }

    public void Stop()
    {
        lock (gate) {
            invitation++; ClearInvitation(); hint = false;
            if (lifetime != null) _ = lifetime.CancelAsync();
            lifetime = null;
            while (clients.Count > 0) Drop(clients[^1]);
            tcp?.Stop(); tcp = null;
            bluetooth?.Dispose(); bluetooth = null;
        }
    }
    public void Dispose() { Stop(); capture.Dispose(); lock (gate) identity.Dispose(); }
}
