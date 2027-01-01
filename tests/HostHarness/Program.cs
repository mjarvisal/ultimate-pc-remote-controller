using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Diagnostics;
using System.Collections.Concurrent;
using System.Text;
using UltimateRemote;

static void Test(bool ok,string msg) {
    if (!ok) throw new Exception(msg);
    Console.WriteLine("OK  "+msg);
}
static void Reject(Action action, string msg) {
    try {action();} catch (InvalidDataException) {Test(true,msg);return;}
    throw new Exception(msg);
}

var gate = new SequenceGate(0);
Test(gate.Accept(1,90,100),"first fresh frame");
Test(!gate.Accept(1,90,2999) && gate.Last == 100,"duplicate does not extend lease");
Test(!gate.Expired(3099) && gate.Expired(3100),"exact 3000 ms deadline");
Reject(()=>gate.Accept(3,110,120),"sequence gap");
Reject(()=>gate.Accept(2,89,120),"monotonic sender time");
Reject(()=>gate.Accept(2,100,900),"delayed command");
var f = new Frame(1,Guid.NewGuid(),1,1,[1,2,3]).Encode();
for(int bit=0;bit<f.Length*8;bit++) {
    var bad=(byte[])f.Clone();
    bad[bit/8]^=(byte)(1<<(bit%8));
    try {await Frame.Read(new MemoryStream(bad),default);throw new Exception("Corruption accepted");}
    catch(Exception e) when (e is InvalidDataException or EndOfStreamException) {}
}
Test(true,$"rejected all {f.Length*8} single-bit corruptions");
var listener = new TcpListener(IPAddress.Loopback,0);
listener.Start();
int port = ((IPEndPoint)listener.LocalEndpoint).Port;
listener.Stop();
var input = new DesktopInput();
long offset=0;
using var host = new Host(input, () => Environment.TickCount64 + Interlocked.Read(ref offset));
string Phone(int n)=>host.Peers.Single(p=>p.Name==$"Phone {n}").Fingerprint;
bool OwnsDesktop(int n)=>host.Clients.SingleOrDefault(p=>p.DesktopOwner)?.Fingerprint==Phone(n);
bool Pads(params int[] masks)=>input.ActivePads.Values.Order().SequenceEqual(masks.Order());
static string NewTestIdentity() {
    using var key=ECDsa.Create(ECCurve.NamedCurves.nistP256);
    var request=new CertificateRequest("CN=Temporary test phone",key,HashAlgorithmName.SHA256);
    using var certificate=request.CreateSelfSigned(DateTimeOffset.UtcNow.AddDays(-1),DateTimeOffset.UtcNow.AddDays(1));
    // Only the test pipe receives this disposable identity. Never persist it in either endpoint.
    return Convert.ToBase64String(certificate.Export(X509ContentType.Pkcs12,"testonly"));
}
int approvals=0;
bool qrSuccess=false;
bool multiSuccess=false;
int beforeMulti=0;
(Guid Owner,long Click) previousFocus=default;
host.QrApproval += (name, peer, ticket) => {
    if(name!="Scan test" || peer.Length!=64 || ticket!=host.PairingId) throw new Exception("Invalid confirmation");
    return Task.FromResult(Interlocked.Increment(ref approvals)>1);
};
int attempts=0, connections=0;
long ended=0;
host.Pairing += (device,key) => Task.FromResult<string?>(++attempts==1 ? "12345678":"87654321");
host.ConnectionChanged += active => {
    if(active) Interlocked.Increment(ref connections);
    else ended=Environment.TickCount64;
};
host.Status += message=>Console.WriteLine("    "+message);
using var stopRelay = new CancellationTokenSource();
Task relayRun = Task.CompletedTask;
host.RelayMode=args.Contains("--relay");
host.GamepadOutput=GamepadMode.Xbox360;
host.Start("127.0.0.1",port,true);
if(host.RelayMode) {
    var relay = new UltimateRemote.Relay.TcpRelay(new(IPAddress.Loopback,0,port),Console.WriteLine);
    relayRun=relay.Start(stopRelay.Token);
    port=relay.BoundPort;
}
if(!SpinWait.SpinUntil(()=>BluetoothServer.Port!=0,5000))throw new Exception("Secondary failed to start");
host.SetDisplay(new System.Drawing.Rectangle(0,0,3840,2160),false,false);
host.AllowPreview=true;
host.OpenPairing();
var info = new ProcessStartInfo("java") { UseShellExecute=false, RedirectStandardOutput=true, RedirectStandardInput=true };
foreach(var arg in new[]{"-cp",args[0],"eu.pulzargames.remote.ProtocolTest",args[1],port.ToString(),BluetoothServer.Port.ToString(),Host.Hash(Identity.Current!), host.RelayMode ? "relay" : "direct"})info.ArgumentList.Add(arg);
using var java=Process.Start(info)!;
while(await java.StandardOutput.ReadLineAsync().WaitAsync(TimeSpan.FromSeconds(20)) is string line) {
    Console.WriteLine("    "+line);
    string response="OK";
    switch(line) {
        case "DENIED":
            Test(host.Peers.Count==0 && attempts==1,"wrong PIN denied and nothing persisted");
            Test(input.PadCalls.IsEmpty,"no gamepad on rejected enrollment");
            host.OpenPairing();break;
        case "PAIRED":
            Test(host.Peers.Single().Name=="Cross-platform" && attempts==2,"mutual TLS and enrollment");
            Test(input.PadCalls.SequenceEqual(["Start Xbox360"]),"attach one Xbox controller before any report");
            host.Hint(true);break;
        case "CHECK":
            Test(input.Log.SequenceEqual(new[]{"Move 7,-9","Button 1 True","Button 1 False","Text Ääö Ş 中文 🖋","Key 65 True"}),"redundant input deduplication, Unicode and failover");
            Test(input.PadCalls.SequenceEqual(["Start Xbox360","Update 4","Update 8"]),
                "one Xbox controller across dual paths, duplicate report and first-path loss");
            Test(input.PadAxes.SequenceEqual(Enumerable.Repeat((-1f,.5f,.25f,-.75f,.125f,1f),2)),
                "both sticks and independent analog triggers reach the output intact");
            Test(connections==1,"secondary is part of same session");break;
        case "TIMED":
            Test(SpinWait.SpinUntil(()=>Volatile.Read(ref ended)!=0,1000),"watchdog closed both streams");
            long latency=ended-input.HeldAt;
            Test(latency is >= 2990 and < 3400,"release after "+latency+" ms of silence");
            Test(input.PadCalls.SequenceEqual(["Start Xbox360","Update 4","Update 8","Reset"]),
                "timeout detaches the Xbox controller");
            input.PadCalls.Clear();
            Test(input.Log.Last()=="Reset","held input cleared");break;
        case "STALL":
            CaptureWorker.Block=new(TaskCreationOptions.RunContinuationsAsynchronously);
            break;
        case "CHANGE":
            Test(SpinWait.SpinUntil(()=>CaptureWorker.Waiting,1000),"Media request stalled off the input path");
            host.SetDisplay(System.Drawing.Rectangle.Empty,false,false);
            break;
        case "RESUME":
            Test(input.Log.Last()=="Key 68 True" && connections==2, "Held key survives absent display and blocked preview");
            CaptureWorker.Block!.TrySetResult(true);
            host.SetDisplay(new System.Drawing.Rectangle(-1920,0,1920,1080),true,false);
            break;
        case "MEDIA-CHECK":
            Test(input.Log.TakeLast(4).SequenceEqual(new[]{"Key 68 True","Touch 0","Touch 2","Key 68 False"}),
                "Old contacts ignored, new contacts accepted, key released, media loss isolated");
            Test(connections==2,"No extra controller or reconnect on monitor replacement");
            break;
        case "REVOKE":
            Test(input.PadCalls.SequenceEqual(["Start Xbox360","Update 16","Neutral","Update 32"]),
                "one reconnect and no controller churn on media loss, display change or keyboard reset");
            host.Revoke(host.Peers.Single().Fingerprint);
            Test(input.PadCalls.Last()=="Reset","revocation detaches the Xbox controller");
            Test(host.Peers.Count==0,"revocation persisted");break;
        case "IMAGE6": {
            using var invite=new QrInvite(IPAddress.Parse("fd12:3456::55"),55555,Host.Hash(Identity.Current!),out var payload);
            response=Convert.ToBase64String(QrInvite.Png(payload));
            break;
        }
        case "IMAGE4": {
            using var invite=new QrInvite(IPAddress.Parse("192.168.50.20"),port,Host.Hash(Identity.Current!),out var payload);
            response=Convert.ToBase64String(QrInvite.Png(payload));
            break;
        }
        case "QR": {
            Test(host.RelayMode && host.Peers.Count==0,"No saved approval before enrollment");
            var payload=host.OpenQrPairing("192.168.50.20",port);
            response=Convert.ToBase64String(QrInvite.Png(payload)); break;
        }
        case "CANCEL":
            host.CancelQrPairing();
            Test(host.Peers.Count==0 && approvals==0,"Cancellation retains no trust");
            break;
        case "EXPIRE":
            Interlocked.Add(ref offset,91000);
            break;
        case "DENY-CHECK":
            Test(host.Peers.Count==0 && approvals==1,"Expired, cancelled, altered and wrong-mode tickets refused before approval, denial consumed valid ticket");break;
        case "BAD-ACK":
            Test(host.Peers.Count==0 && approvals==2,"Malformed final phone confirmation rejected");
            break;
        case "NO-ACK":
            // Wait for the relay to propagate EOF and the admission lock to clear.
            Test(SpinWait.SpinUntil(() => {
                try { host.OpenPairing(); return true; }
                catch (InvalidOperationException) { return false; }
            }, 2000), "Pending QR admission cleared on socket close");
            Test(host.Peers.Count==0 && approvals==3,"A closed phone cannot pair after desktop approval");
            break;
        case "QR-PAIRED":
            Test(host.Peers.Single().Name=="Scan test" && approvals==4,"QR enrollment after explicit approval and final phone confirmation");
            host.Revoke(host.Peers.Single().Fingerprint);
            qrSuccess=true;
            break;
        case "DONE":
            Test(!host.RelayMode || qrSuccess && approvals==4 && host.Peers.Count==0,"QR state and replay protection");
            break;
        case "MULTI-BEGIN":
            Test(attempts==2 && connections==(host.RelayMode?3:2),"pinned reconnect, changed-key failure and revocation enforcement");
            host.CancelPairing();
            break;
        case "NEW-PHONE":
            host.OpenPairing();
            response=NewTestIdentity();
            break;
        case "PHONE-CLOSED":
            if(!SpinWait.SpinUntil(()=>host.Clients.Count==0 && input.ActivePads.IsEmpty,2000))
                throw new Exception("Enrolled test phone failed to detach");
            input.Log.Clear();
            input.PadCalls.Clear();
            beforeMulti=connections;
            break;
        case "FOUR-PHONES":
            Test(host.Peers.Count==5 && host.Clients.Count==4 && connections==beforeMulti+1 &&
                host.Clients.Single(c=>c.Fingerprint==Phone(0)).Paths=="TCP + Bluetooth" &&
                input.PadCalls.SequenceEqual(Enumerable.Repeat("Start Xbox360",4)),
                "four controllers plus a backup, fifth refused without disturbing the current players");
            Test(OwnsDesktop(0),"first arrival wins a priority tie");
            bool blocked=false;
            try { host.OpenPairing(); } catch(InvalidOperationException) { blocked=true; }
            Test(blocked,"pairing blocked at capacity");
            break;
        case "PRIORITY":
            Test(Pads(4,8,16,0) && input.PadCalls.TakeLast(5).SequenceEqual(
                ["Update 4","Update 8","Update 16","Update 32","Neutral"]),
                "four independent gamepads and isolated per-phone neutral");
            Test(input.Log.SequenceEqual(["Key 65 True"]),
                "other phones cannot type, click or release the desktop owner's held key");
            host.SetPriority(Phone(1),100);
            host.SetPriority(Phone(2),50);
            Test(OwnsDesktop(1) && input.Log.SequenceEqual(["Key 65 True","Reset"]) && Pads(4,8,16,0),
                "live priority change releases shared inputs and preserves every gamepad");
            break;
        case "PREEMPTED":
            Test(input.Log.SequenceEqual(["Key 65 True","Reset","Key 66 True"]) && OwnsDesktop(1),
                "desktop input and preview access follow the new owner");
            break;
        case "OWNER-LEFT":
            Test(SpinWait.SpinUntil(()=>host.Clients.Count==3 && OwnsDesktop(2),2000) &&
                input.Log.Last()=="Reset" && Pads(4,16,0),
                "highest-priority remaining phone takes over on last-path disconnect");
            break;
        case "THIRD-OWNER":
            Test(input.Log.Last()=="Text third","replacement desktop owner can type");
            previousFocus=host.FocusContext;
            host.OpenPairing();
            input.Log.Clear();
            break;
        case "PAIR-PAUSED":
            Test(host.Clients.All(c=>!c.DesktopOwner) && input.Log.IsEmpty && Pads(4,64,0),
                "pairing pauses shared input and preview while virtual controllers stay active");
            host.CancelPairing();
            Test(!host.TryHint(previousFocus,true),"stale keyboard hints rejected after resuming control");
            host.Revoke(Phone(3));
            Test(OwnsDesktop(2) && Pads(4,64),"revoking a non-owner preserves the other sessions");
            break;
        case "FIRST-AGAIN":
            Test(SpinWait.SpinUntil(()=>host.Clients.Count==1 && OwnsDesktop(0),2000) && Pads(4),
                "initial controller resumes after higher priority phones leave");
            break;
        case "MULTI-END":
            Test(SpinWait.SpinUntil(()=>host.Clients.Count==0 && input.ActivePads.IsEmpty,2000)
                && input.Log.TakeLast(2).SequenceEqual(["Text first","Reset"]) &&
                input.PadCalls.Count(s=>s=="Reset")==4,"last disconnect releases all four controllers");
            break;
        case "PAIR-DURING-PLAY":
            Test(OwnsDesktop(0) && Pads(4), "first phone active before new pairing");
            host.OpenPairing();
            break;
        case "PLAYER-ADDED":
            Test(OwnsDesktop(0) && Pads(4,8) && host.Clients.Count==2,
                "pairing and joining a second player preserves prior gamepad state");
            break;
        case "OWNER-RECONNECTED":
            Test(OwnsDesktop(1) && Pads(4,8,16) && input.Log.Last()=="Key 67 True",
                "saved priority automatically preempts on reconnect");
            break;
        case "OWNER-TIMED-OUT":
            Test(OwnsDesktop(0) && Pads(4,8) && input.Log.TakeLast(2).SequenceEqual(["Reset","Text resumed"]),
                "silent owner timeout releases its key and controller while others continue");
            break;
        case "PLAY-END":
            Test(SpinWait.SpinUntil(()=>host.Clients.Count==0 && input.ActivePads.IsEmpty,2000),
                "all reconnected gamepads released");
            multiSuccess=true;
            break;
        default: throw new Exception("Unknown Java test event "+line);
    }
    await java.StandardInput.WriteLineAsync(response);
}
await java.WaitForExitAsync();
Test(java.ExitCode==0 && multiSuccess,"multi-controller protocol completed");
host.Stop();
stopRelay.Cancel();
await relayRun;
Console.WriteLine("Cross-platform tests passed.");

namespace UltimateRemote {
internal sealed record Peer(string Name,string Fingerprint,int Priority=0);
internal sealed class Identity : IDisposable {
    private readonly ECDsa key=ECDsa.Create(ECCurve.NamedCurves.nistP256);
    public static X509Certificate2? Current;
    public X509Certificate2 Certificate {get;}
    private readonly Dictionary<string,Peer> store=new();
    public Identity() {
        var request=new CertificateRequest("CN=Loopback Test",key,HashAlgorithmName.SHA256);
        Certificate=Current=request.CreateSelfSigned(DateTimeOffset.UtcNow.AddDays(-1),DateTimeOffset.UtcNow.AddDays(1));
    }
    public IReadOnlyList<Peer> List()=>store.Values.ToArray();
    public int Priority(string peer)=>store.TryGetValue(peer,out var value) ? value.Priority : 0;
    public void SetPriority(string peer,int priority) {
        if(!store.TryGetValue(peer,out var value)) throw new InvalidOperationException("Unknown peer");
        if(priority is < 0 or > 100) throw new ArgumentOutOfRangeException(nameof(priority));
        store[peer]=value with {Priority=priority};
    }
    public void Store(string fp,string? name) {
        if(name==null)store.Remove(fp);
        else store[fp]=new Peer(name,fp,Priority(fp));
    }
    public void Dispose(){Certificate.Dispose();key.Dispose();}
}
internal sealed class BluetoothServer : IDisposable {
    public static int Port;
    private readonly TcpListener radio = new(IPAddress.Loopback,0);
    public Task Start(Action<Stream> admit,CancellationToken token) {
        radio.Start();
        Port=((IPEndPoint)radio.LocalEndpoint).Port;
        _=Task.Run(async ()=>{
            try {while(!token.IsCancellationRequested)admit((await radio.AcceptTcpClientAsync(token)).GetStream());}
            catch(Exception) when (token.IsCancellationRequested){}
        });
        return Task.CompletedTask;
    }
    public void Dispose()=>radio.Stop();
}
internal sealed class Gamepad(DesktopInput input) : IDisposable {
    public string Status => "";
    public void Start(GamepadMode mode) {
        input.PadCalls.Enqueue($"Start {mode}");
        if(!input.ActivePads.TryAdd(this,0)) throw new InvalidOperationException("Gamepad already connected");
    }
    public string? Update(int b,float lx,float ly,float rx,float ry,float lt,float rt){
        input.PadCalls.Enqueue($"Update {b}");
        input.PadAxes.Enqueue((lx,ly,rx,ry,lt,rt));
        input.ActivePads[this]=b;
        return null;
    }
    public void Neutral() {
        input.PadCalls.Enqueue("Neutral");
        input.ActivePads[this]=0;
    }
    public void Reset() {
        if(input.ActivePads.TryRemove(this,out _)) input.PadCalls.Enqueue("Reset");
    }
    public void Dispose()=>Reset();
}
internal sealed class DesktopInput {
    public ConcurrentQueue<string> Log=new();
    public readonly ConcurrentDictionary<Gamepad,int> ActivePads=new();
    public readonly ConcurrentQueue<string> PadCalls=new();
    public readonly ConcurrentQueue<(float,float,float,float,float,float)> PadAxes=new();
    public long HeldAt;
    public void Key(int k,bool down) {HeldAt=Environment.TickCount64;Log.Enqueue($"Key {k} {down}");}
    public void Text(string s)=>Log.Enqueue("Text "+s);
    public void Button(int id,bool down)=>Log.Enqueue($"Button {id} {down}");
    public void Move(int x,int y)=>Log.Enqueue($"Move {x},{y}");
    public void Wheel(int x,int y)=>throw new NotSupportedException();
    public void Touch(int id,int phase,float x,float y,float p)=>Log.Enqueue("Touch "+phase);
    public void Pad(int id,int phase,float x,float y,float p)=>throw new NotSupportedException();
    public void Reset()=>Log.Enqueue("Reset");
    public void SetDisplay(System.Drawing.Rectangle display) {}
}
internal sealed class CaptureWorker:IDisposable {
    internal static volatile TaskCompletionSource<bool>? Block;
    internal static volatile bool Waiting;
    public string? SoftwareStatus => null;
    public void Reset() {}
    public void Dispose() {}
    public async Task<PreviewResult> Request(PreviewJob job) {
        if(Block is {} b){Waiting=true;await b.Task;Block=null;}
        return new PreviewResult(135,job.Packet(job.MaxW,job.MaxH,job.Codec,true,true,job.Fps,3,new byte[120000]));
    }
}
}
