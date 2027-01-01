using System.IO;
using System.Drawing;
using System.Net.Security;
using static System.Buffers.Binary.BinaryPrimitives;
using static UltimateRemote.Frame;

namespace UltimateRemote;

internal sealed partial class Host
{
    private readonly CaptureWorker capture = new();
    private int revision = 1;
    private Rectangle display;
    private string monitorKey="";
    private bool hardwareAllowed, gdiOnly;
    private string? ffmpegPath;
    public string? SoftwareStatus => capture.SoftwareStatus;
    private long stableAfter;

    // Change the touch coordinate space atomically without tearing down the session.
    public void SetDisplay(Rectangle bounds, bool allowHardware, bool settle = true, string key = "", bool compatibility = false, string? ffmpeg = null)
    {
        lock (gate)
        {
            revision++;
            display = bounds;
            monitorKey=key;
            gdiOnly = compatibility;
            hardwareAllowed = allowHardware && !compatibility;
            ffmpegPath = compatibility ? null : ffmpeg;
            stableAfter = settle ? Now + 180 : 0;
            input.SetDisplay(bounds);
            capture.Reset();
            if (desktop is { } s)
            {
                s.TouchVersion = 0;
                if (s.Modern)
                {
                    byte[] stamp = new byte[4];
                    WriteInt32BigEndian(stamp, revision);
                    // Hints may be coalesced or dropped. Every frame also carries its revision.
                    foreach (var path in s.Paths)
                        if (path.Queue.Reader.Count<8) path.Queue.Writer.TryWrite((136,stamp));
                }
            }
        }
    }

    private async Task Media(SslStream tls, PathState path, Guid id, string peer)
    {
        var token = path.Stop.Token;
        Session owner;
        lock(gate)
        {
            token.ThrowIfCancellationRequested();
            owner = Find(peer) ?? throw new InvalidDataException("A controller must connect first.");
            Require(!path.Radio && owner.Id == id && !owner.Clock.Expired(Now) &&
                    owner.Paths.Any(p=>!p.Radio));
            if (owner.Video is { } old) old.Cancellation = old.Stop.CancelAsync();
            owner.Video=path;
            owner.Modern=true;
        }
        try
        {
            long seq=0, sent=0, lastTime=0;
            await Send(128, []);
            while(!token.IsCancellationRequested)
            {
                path.Stop.CancelAfter(6000);
                var f=await Frame.Read(tls,token);
                Require(f.Session==id && f.Kind==15 && f.Seq==++seq && f.Time>=lastTime);
                lastTime=f.Time;
                Task<PreviewResult> work;
                int version;
                lock(gate)
                {
                    token.ThrowIfCancellationRequested();
                    Require(clients.Contains(owner) && owner.Video==path && !owner.Clock.Expired(Now));
                    version=revision;
                    var job=PreviewJob.Parse(path.StreamId,revision,display,f.Body,true,false,hardwareAllowed,ffmpegPath);
                    work = owner == desktop ? Request(job)
                        : Task.FromResult(PreviewResult.Unavailable);
                }
                var answer=await work.WaitAsync(token);
                lock(gate)
                {
                    token.ThrowIfCancellationRequested();
                    Require(clients.Contains(owner) && owner.Video==path && !owner.Clock.Expired(Now));
                    if (owner != desktop || revision!=version || !allowPreview) answer=PreviewResult.Unavailable;
                    else if(answer.Kind==135) owner.TouchVersion=revision;
                }
                await Send(answer.Kind,answer.Body);
                if (answer.Kind!=135) await Task.Delay(answer.Kind==132?100:4,token);
            }
            async Task Send(byte kind,byte[] body)
            {
                await tls.WriteAsync(new Frame(kind,id,++sent,Now,body).Encode(),token);
                await tls.FlushAsync(token);
            }
        }
        finally
        {
            lock(gate)
            {
                if (owner.Video==path)
                {
                    owner.Video=null;
                    if (owner == desktop) capture.Reset();
                }
            }
        }
    }

    private Task<PreviewResult> Request(PreviewJob job)
    {
        if (!allowPreview || display.Width<=0 || display.Height<=0) return Task.FromResult(PreviewResult.Unavailable);
        if (Now<stableAfter) return Task.FromResult(PreviewResult.Wait);
        return capture.Request(job.ForCapture(monitorKey, gdiOnly));
    }

    // Only the compact Bluetooth preview and legacy clients use the control stream.
    private void Preview(Session s,Frame f)
    {
        var p=s.Paths.FirstOrDefault(path=>!path.Radio) ?? s.Paths[0];
        if (s != desktop) { p.Queue.Writer.TryWrite((132, [])); return; }
        bool modern=f.Kind==15;
        if (modern) s.Modern=true;
        if (s.PreviewBusy || Now-s.LastPreview < (p.Radio ? 330 : 65)) { p.Queue.Writer.TryWrite((133,[])); return; }
        var job=PreviewJob.Parse(p.StreamId,revision,display,f.Body,modern,p.Radio,false);
        s.PreviewBusy=true;
        s.LastPreview=Now;
        _=FinishAsync(Request(job));
        async Task FinishAsync(Task<PreviewResult> work)
        {
            try
            {
                var response=await work;
                lock(gate)
                {
                    if(desktop!=s || !s.Paths.Contains(p) || job.Revision!=revision) return;
                    if(!allowPreview) response=PreviewResult.Unavailable;
                    if(response.Kind==135)
                    {
                        s.TouchVersion=revision;
                        if(!modern) response=new PreviewResult(131,[..response.Body[..16],..response.Body[32..]]);
                    }
                    p.Queue.Writer.TryWrite((response.Kind,response.Body));
                }
            }
            catch { /* An optional preview must not close an input path. */ }
            finally { lock(gate) s.PreviewBusy=false; }
        }
    }
}
