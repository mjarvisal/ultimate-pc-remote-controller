using System.Drawing;
using System.Drawing.Imaging;
using System.IO;
using System.Runtime.InteropServices;
using static UltimateRemote.EncoderNative;

namespace UltimateRemote;

// Optional, one-instance-per-preview Media Foundation hardware MFT. The MTA capture
// worker owns all calls including disposal. No transform or event pump on input threads.
// Failure is intentionally surfaced to the worker, which can use the JPEG path instead.
internal sealed class HardwareEncoder : IDisposable
{
    private const int MaxInFlight = 4;
    private readonly int width, height, fps, bitrate;
    private readonly bool hevc;
    private readonly EncoderFrame accessUnits;
    private readonly Queue<(long Index, bool Key, byte[] Data)> ready = new();
    private nint activation, transform, events, codec;
    private uint inputId, outputId;
    private InputInfo inputInfo;
    private OutputInfo outputInfo;
    private int credits;
    private long submitted, received;
    private bool comStarted, mfStarted, streaming, disposed;
    private Guid Format => hevc ? Hevc : Avc;
    internal bool LastKeyFrame { get; private set; }
    internal long LastInputIndex { get; private set; } = -1;

    internal HardwareEncoder(bool hevc, int width, int height, int fps, int bitrateBitsPerSecond)
    {
        if (width is < 16 or > 4096 || height is < 16 or > 4096 || ((width | height) & 1) != 0 ||
            fps is < 1 or > 120 || bitrateBitsPerSecond <= 0)
            throw new ArgumentException("Unsupported preview dimensions, rate or bitrate.");
        this.width = width;
        this.height = height;
        this.fps = fps;
        this.hevc = hevc;
        bitrate = bitrateBitsPerSecond;
        accessUnits = new EncoderFrame(hevc);
        try
        {
            Check(CoInitializeEx(0, 0)); // COINIT_MULTITHREADED
            comStarted = true;
            Check(MFStartup(0x00020070, 1)); // MFSTARTUP_NOSOCKET
            mfStarted = true;
            SelectHardware();
        }
        catch { Dispose(); throw; }
    }

    private void SelectHardware()
    {
        Guid category = new("f79eac7d-e545-4387-bdee-d647d7bde42a"); // MFT_CATEGORY_VIDEO_ENCODER
        StreamFormat input = new() { Major = Video, Subtype = Nv12 };
        StreamFormat output = new() { Major = Video, Subtype = Format };
        // MFT_ENUM_FLAG_HARDWARE | MFT_ENUM_FLAG_SORTANDFILTER. No software or transcode MFTs.
        Check(MFTEnumEx(category, 0x44, in input, in output, out var pointers, out uint count));
        Exception? lastError = null;
        try
        {
            for (int i = 0; i < count; ++i)
            {
                activation = Marshal.ReadIntPtr(pointers, i * IntPtr.Size);
                Marshal.WriteIntPtr(pointers, i * IntPtr.Size, 0);
                try
                {
                    transform = Activate(activation);
                    UnlockAsync(transform);
                    events = Query(transform, EventGenerator);
                    codec = Query(transform, CodecApi, optional: true);
                    (inputId, outputId) = StreamIds(transform);
                    Configure();
                    return;
                }
                catch (Exception ex)
                {
                    lastError = ex;
                    CloseTransform();
                }
            }
        }
        finally
        {
            for (int i = 0; i < count; ++i)
            {
                nint obj = Marshal.ReadIntPtr(pointers, i * IntPtr.Size);
                Release(ref obj);
            }
            Marshal.FreeCoTaskMem(pointers);
        }
        throw new NotSupportedException("No available hardware encoder for the requested preview format.", lastError);
    }

    private void Configure()
    {
        // Bound latency through the queue and forbid B-frames. Do not request
        // real-time scheduling, exclusive control, or OS/GPU priority changes.
        CodecUInt(codec, new("1c0608e9-370c-4710-8a58-cb6181c42423"), 0); // CBR
        CodecUInt(codec, new("f7222374-2144-4815-b550-a37f8e12ee52"), (uint)bitrate);
        CodecUInt(codec, new("8d390aac-dc5c-4200-b57f-814d04babab2"), 0); // B-picture count
        CodecUInt(codec, new("95f31b26-95a4-41aa-9303-246a7fc6eef1"), (uint)(fps * 2)); // GOP
        SetVideoType(output: true); // MF video encoders negotiate the compressed side first.
        SetVideoType(output: false);
        inputInfo = GetInputInfo(transform, inputId);
        if (inputInfo.Size > width * height * 3 / 2)
            throw new NotSupportedException("Encoder requires padded NV12 surfaces.");
        ReadFormat();
        Check(Message(transform, 0x10000000)); // MFT_MESSAGE_NOTIFY_BEGIN_STREAMING
        streaming = true;
        Check(Message(transform, 0x10000003)); // MFT_MESSAGE_NOTIFY_START_OF_STREAM
    }

    private void SetVideoType(bool output)
    {
        Check(MFCreateMediaType(out nint type));
        try
        {
            SetGuid(type, new("48eba18e-f8c9-4687-bf11-0a74c9f96a8f"), Video);
            SetGuid(type, Subtype, output ? Format : Nv12);
            SetRatio(type, FrameSize, width, height);
            SetRatio(type, new("c459a2e8-3d2c-4e44-b132-fee5156c7bb0"), fps, 1); // FRAME_RATE
            SetRatio(type, new("c6376a1e-8d0a-4027-be45-6d9a0ad39bb6"), 1, 1); // PIXEL_ASPECT_RATIO
            SetUInt(type, new("e2724bb8-e676-4806-b4b2-a8d6efb44ccd"), 2); // Progressive
            SetUInt(type, new("3e23d450-2c75-4d25-a00e-b91670d12327"), 1); // BT.709 matrix
            SetUInt(type, new("dbfbe4d7-0740-4ee0-8192-850ab0e21935"), 2); // BT.709 primaries
            SetUInt(type, new("c21b8ee5-b956-4071-8daf-325edf5cab11"), 2); // Limited range
            if (output)
            {
                SetUInt(type, new("20332624-fb0d-4d9e-bd0d-cbf6786c102e"), (uint)bitrate);
                SetUInt(type, new("ad76a80b-2d5c-4e0b-b375-64e520137036"), hevc ? 1u : 66u); // Main 8 / Baseline
            }
            else
            {
                SetUInt(type, new("644b4e48-1e02-4516-b0eb-c01ca9d49ac6"), (uint)width); // Stride
                SetUInt(type, new("b8ebefaf-b718-4e04-b0a9-116775e3321b"), 1); // Fixed sample size
                SetUInt(type, new("dad3ab78-1990-408b-bce2-eba673dacc10"), (uint)(width * height * 3 / 2));
                SetUInt(type, new("c9173739-5e56-461c-b713-46fb995cb95f"), 1); // Independent samples
            }
            SetType(transform, output, output ? outputId : inputId, type);
        }
        finally { Release(ref type); }
    }

    private void ReadFormat()
    {
        outputInfo = GetOutputInfo(transform, outputId);
        nint type = CurrentOutput(transform, outputId);
        try { accessUnits.Header(SequenceHeader(type)); }
        finally { Release(ref type); }
    }

    private void Renegotiate()
    {
        // Some devices publish their SPS/PPS only after processing the first sample.
        for (uint i = 0; i < 16; ++i)
        {
            nint type = AvailableOutput(transform, outputId, i);
            try
            {
                if (!Matches(type, Format, width, height)) continue;
                SetType(transform, true, outputId, type);
                ReadFormat();
                return;
            }
            finally { Release(ref type); }
        }
        throw new NotSupportedException("Encoder changed resolution or video format.");
    }

    internal static bool IsKeyFrame(ReadOnlySpan<byte> annexB, bool hevc) => EncoderFrame.IsKeyFrame(annexB, hevc);

    internal void RequestKeyFrame()
    {
        ObjectDisposedException.ThrowIf(disposed, this);
        CodecUInt(codec, new("398c1b98-8353-475a-9ef2-8f265d260345"), 1);
    }

    // Submit precisely one image. Its output can arrive in a later call. Match the
    // output PTS to the original viewport so a zoom cannot use the wrong coordinates.
    internal byte[]? Encode(Bitmap frame)
    {
        ObjectDisposedException.ThrowIf(disposed, this);
        if (frame.Width != width || frame.Height != height) throw new ArgumentException("Frame size changed.");
        long deadline = Environment.TickCount64 + (submitted == 0 ? 300 : 75);
        while (credits == 0 || submitted - received >= MaxInFlight)
        {
            if (Environment.TickCount64 >= deadline)
                throw new TimeoutException("Hardware encoder did not request another input.");
            PumpOnce();
        }
        Submit(frame);
        ++submitted;
        --credits;
        deadline = Environment.TickCount64 + (submitted == 1 ? 65 : 22);
        while (ready.Count == 0 && Environment.TickCount64 < deadline) PumpOnce();
        if (!ready.TryDequeue(out var result)) return null;
        LastInputIndex = result.Index;
        LastKeyFrame = result.Key;
        return result.Data;
    }

    private void PumpOnce()
    {
        // An asynchronous MFT grants one credit per NeedInput and one ProcessOutput
        // call per HaveOutput. Poll without installing callbacks on Media Foundation.
        switch (NextEvent(events))
        {
            case null: Thread.Sleep(1); break;
            case 601: credits = checked(credits + 1); break;
            case 602: Receive(); break;
        }
    }

    private long Time(long index) => checked(index * 10_000_000L) / fps;

    private void Submit(Bitmap frame)
    {
        uint bytes = (uint)(width * height * 3 / 2);
        nint buffer = NewBuffer(bytes, inputInfo.Alignment);
        nint sample = 0;
        try
        {
            var dst = Lock(buffer, true);
            try { WriteNv12(frame, dst); }
            finally { Unlock(buffer); }
            SetLength(buffer, bytes);
            Check(MFCreateSample(out sample));
            Attach(sample, buffer);
            Stamp(sample, Time(submitted), Time(submitted + 1) - Time(submitted));
            ProcessInput(transform, inputId, sample);
        }
        finally { Release(ref sample); Release(ref buffer); }
    }

    private unsafe void WriteNv12(Bitmap frame, Span<byte> dst)
    {
        var bitmap = frame.LockBits(new Rectangle(0, 0, width, height), ImageLockMode.ReadOnly, PixelFormat.Format32bppRgb);
        try
        {
            var start = (byte*)bitmap.Scan0;
            if (bitmap.Stride < 0) start += checked(bitmap.Stride * (height - 1));
            var source = new ReadOnlySpan<byte>(start, checked(Math.Abs(bitmap.Stride) * height));
            EncoderFrame.ToNv12(source, bitmap.Stride, width, height, dst);
        }
        finally { frame.UnlockBits(bitmap); }
    }

    private void Receive()
    {
        var output = new Output { Id = outputId };
        nint supplied = 0;
        try
        {
            if ((outputInfo.Flags & 0x300) == 0) // Neither PROVIDES_SAMPLES nor CAN_PROVIDE_SAMPLES
            {
                Check(MFCreateSample(out supplied));
                var buffer = NewBuffer(Math.Max(1048576u, outputInfo.Size), outputInfo.Alignment);
                try { Attach(supplied, buffer); }
                finally { Release(ref buffer); }
                output.Sample = supplied;
            }
            int hr = ProcessOutput(transform, ref output);
            if (hr == StreamChange) { Renegotiate(); return; }
            Check(hr);
            if ((output.Status & 0x300) == 0x300 || output.Sample == 0) return; // MFT_OUTPUT_DATA_BUFFER_NO_SAMPLE
            if ((output.Status & 0x01000000) != 0) throw new InvalidDataException("Partial hardware output.");
            if (received >= submitted || ready.Count >= MaxInFlight)
                throw new InvalidDataException("Hardware encoder exceeded its queue limit.");
            long time = SampleTime(output.Sample);
            long index = checked(time * fps + 5_000_000) / 10_000_000;
            if (time < 0 || index != received) throw new InvalidDataException("Reordered or unmatched video timestamp.");
            if (received == 0) ReadFormat();
            var data = accessUnits.Package(ReadSample(output.Sample), out bool key);
            if (!key && received == 0) throw new InvalidDataException("Expected a random-access first frame.");
            ready.Enqueue((index, key, data));
            ++received;
        }
        finally
        {
            Release(ref output.Events);
            if (output.Sample != supplied) Release(ref output.Sample);
            Release(ref supplied);
        }
    }

    private void CloseTransform()
    {
        if (streaming)
        {
            // Discard pending images on teardown. No need to drain a disconnected preview.
            _ = Message(transform, 0);          // MFT_MESSAGE_COMMAND_FLUSH
            _ = Message(transform, 0x10000001); // MFT_MESSAGE_NOTIFY_END_STREAMING
            streaming = false;
        }
        if (activation != 0 && transform != 0) ShutdownObject(activation);
        Release(ref events);
        Release(ref codec);
        Release(ref transform);
        Release(ref activation);
        ready.Clear();
    }

    public void Dispose()
    {
        if (disposed) return;
        disposed = true;
        try { CloseTransform(); }
        finally
        {
            if (mfStarted) _ = MFShutdown();
            if (comStarted) CoUninitialize();
        }
    }
}
