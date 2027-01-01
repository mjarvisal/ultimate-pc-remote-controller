using System.Drawing;
using System.Drawing.Imaging;
using System.IO;

namespace UltimateRemote;

// One dedicated, below-normal MTA owns every graphics and codec object. No waiting
// on capture, compression, codec teardown or media writes while holding Host.gate.
internal sealed class CaptureWorker : IDisposable
{
    private sealed record Work(PreviewJob Job, int Epoch, TaskCompletionSource<PreviewResult> Done);
    private readonly object sync=new();
    private readonly AutoResetEvent signal=new(false);
    private readonly Thread thread;
    private Work? pending;
    private volatile int epoch;
    private volatile bool stopping;
    private bool busy;
    public CaptureWorker()
    {
        thread=new Thread(Loop) { Name="Drawing preview", IsBackground=true, Priority=ThreadPriority.BelowNormal };
        thread.SetApartmentState(ApartmentState.MTA);
        thread.Start();
    }
    public Task<PreviewResult> Request(PreviewJob job)
    {
        lock(sync)
        {
            if(stopping || busy || pending!=null) return Task.FromResult(PreviewResult.Wait);
            var done=new TaskCompletionSource<PreviewResult>(TaskCreationOptions.RunContinuationsAsynchronously);
            pending=new Work(job,epoch,done);
            signal.Set();
            return done.Task;
        }
    }
    public void Reset()
    {
        lock(sync)
        {
            if(stopping) return;
            epoch++;
            pending?.Done.TrySetResult(PreviewResult.Unavailable);
            pending=null;
            signal.Set();
        }
    }
    public void Dispose()
    {
        lock(sync)
        {
            if(stopping) return;
            Reset(); stopping=true; signal.Set();
        }
        // Never block a disconnect on a graphics driver.
        if(thread.Join(400)) signal.Dispose();
    }

    private DisplayGrabber? grabber;
    private HardwareEncoder? encoder;
    private FfmpegEncoder? software;
    private byte[] nv12 = [];
    internal volatile string? SoftwareStatus;
    private Guid owner;
    private (int Kind,Size Size,int Fps,int Rate,string? FfmpegPath) config;
    private int serial, failedCodec, misses;
    private long next, inputIndex, idle;
    private readonly Dictionary<long,PreviewJob> metadata=[];
    private static readonly Lazy<ImageCodecInfo> jpeg=new(()=>
        ImageCodecInfo.GetImageEncoders().Single(c=>c.FormatID==ImageFormat.Jpeg.Guid));

    private void EndCodec()
    {
        try { encoder?.Dispose(); } catch { }
        try { software?.Dispose(); } catch { }
        software=null; encoder=null; inputIndex=0; misses=0; metadata.Clear();
    }
    private void EndCapture()
    {
        EndCodec();
        try { grabber?.Dispose(); } catch { }
        nv12=[]; SoftwareStatus=null;
        grabber=null; owner=default; next=0; failedCodec=0;
    }
    private void Loop()
    {
        int current=epoch;
        try
        {
            while(!stopping)
            {
                signal.WaitOne(250);
                Work? item;
                int requested;
                lock(sync)
                {
                    if(stopping) break;
                    requested=epoch;
                    item=pending;
                    pending=null;
                    busy=item!=null;
                }
                if(requested!=current || (grabber!=null && Host.Now>idle))
                {
                    EndCapture(); current=requested;
                }
                if(item==null) continue;
                PreviewResult answer;
                try { answer=Process(item.Job); }
                catch { EndCapture(); answer=PreviewResult.Unavailable; }
                lock(sync)
                {
                    busy=false;
                    item.Done.TrySetResult(epoch==item.Epoch ? answer : PreviewResult.Unavailable);
                }
            }
        }
        finally { EndCapture(); }
    }

    private PreviewResult Process(PreviewJob job)
    {
        if(owner!=job.Stream) { EndCapture(); owner=job.Stream; }
        long now=Host.Now;
        if(now<next) return PreviewResult.Wait;
        idle=now+1800;
        int kind=job.Codec==failedCodec ? 0 : job.Codec;
        var (source,size)=Viewport.Plan(job.Display.Size,job.X,job.Y,job.W,job.H,job.MaxW,job.MaxH);
        if(size.Width<64 || size.Height<64) kind=0;
        if(kind>0) size=new Size(size.Width&~1,size.Height&~1);
        int fps=kind==0? Math.Min(15,job.Fps):job.Fps;
        next=now+Math.Max(1,1000/fps);
        // Backend is fixed for this display revision. A switch increments epoch.
        grabber??=new DisplayGrabber(job.GdiOnly);
        grabber.PreferredFps=fps;
        grabber.ExpectedMonitorKey=job.MonitorKey;
        using var bitmap=grabber.Grab(job.Display,source,size);
        if(bitmap==null) return PreviewResult.Wait;
        bool wgc=grabber.Backend.StartsWith("Windows",StringComparison.Ordinal);
        var requested=(kind,size,fps,job.Kbps,job.FfmpegPath);
        if((encoder!=null || software!=null) && config!=requested) EndCodec();
        if(job.FfmpegPath==null) SoftwareStatus=null;
        if(kind>0)
        {
            try
            {
                if(job.FfmpegPath is { } path)
                {
                    if(software==null)
                    {
                        software=new FfmpegEncoder(path,kind==2,size.Width,size.Height,fps,job.Kbps);
                        config=requested;
                        serial++;
                    }
                    int bytes=size.Width*size.Height*3/2;
                    if(nv12.Length<bytes) nv12=new byte[bytes];
                    var input=nv12.AsSpan(0,bytes);
                    EncoderBitmap.WriteNv12(bitmap,input);
                    // No frame reordering or lookahead. Output belongs to this exact crop.
                    var packet=software.Encode(input,out bool key);
                    var result=Pack(job,kind,fps,key,packet);
                    SoftwareStatus=kind==2 ? "Streaming HEVC on the CPU." : "Streaming H.264 on the CPU.";
                    return result;
                }
                if(encoder==null)
                {
                    encoder=new HardwareEncoder(kind==2,size.Width,size.Height,fps,job.Kbps*1000);
                    config=requested;
                    serial++;
                }
                metadata[inputIndex++]=job;
                var data=encoder.Encode(bitmap);
                if(data==null)
                {
                    if(++misses>5 || metadata.Count>8) throw new InvalidDataException("Encoder stalled");
                    return PreviewResult.Wait;
                }
                misses=0;
                long index=encoder.LastInputIndex;
                if(!metadata.Remove(index,out var original) || metadata.Count>8)
                    throw new InvalidDataException("Unmatched encoder timestamp");
                return Pack(original,kind,fps,encoder.LastKeyFrame,data);
            }
            catch
            {
                // A missing feature pack, scarce encoder, output stall or large IDR
                // disables this codec for the rest of the stream. Never retry per frame.
                if(job.FfmpegPath!=null)
                    SoftwareStatus="FFmpeg could not encode this stream. Using JPEG. Check the build and reopen preview to retry.";
                failedCodec=kind;
                EndCodec();
                fps=Math.Min(15,fps);
                next=Math.Max(next,now+1000/fps);
            }
        }
        // Preserve the photographed region if a busy image cannot meet the byte
        // target even at lower quality. Only the transmitted raster gets smaller.
        var image=Jpeg(bitmap, job.Radio, job.Kbps);
        while(image==null)
        {
            if(size.Width<2 || size.Height<2)throw new InvalidDataException("JPEG budget");
            size=new Size(Math.Max(1,size.Width/2),Math.Max(1,size.Height/2));
            using var smaller=new Bitmap(bitmap,size);
            image=Jpeg(smaller,job.Radio,job.Kbps);
        }
        return Pack(job,0,fps,true,image);

        PreviewResult Pack(PreviewJob origin,int codec,int rate,bool key,byte[] pixels)
        {
            byte[] body=origin.Packet(size.Width,size.Height,codec,key,wgc,rate,codec==0?0:serial,pixels);
            // Pace by actual bytes, including independent JPEGs and IDR bursts.
            next=Math.Max(next,now+((long)body.Length+44)*8/job.Kbps);
            return new PreviewResult(135,body);
        }
    }

    private static byte[]? Jpeg(Bitmap frame,bool radio,int kbps)
    {
        using var stream=new MemoryStream();
        int cap=radio?24576:Math.Clamp(kbps*1000/8/2,32768,PreviewJob.MaxImageBytes);
        foreach (long quality in radio?new long[]{55,32,14,6}:new long[]{81,55,32,14,6})
        {
            using var options=new EncoderParameters(1);
            options.Param[0]=new EncoderParameter(System.Drawing.Imaging.Encoder.Quality,quality);
            stream.SetLength(0);
            frame.Save(stream,jpeg.Value,options);
            if(stream.Length<=cap) return stream.ToArray();
        }
        return null;
    }
}
