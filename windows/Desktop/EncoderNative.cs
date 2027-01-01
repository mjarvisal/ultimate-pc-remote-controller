using System.IO;
using System.Runtime.InteropServices;

namespace UltimateRemote;

// Media Foundation ABI for the dedicated capture thread. Slots follow the Windows SDK
// IMF*Vtbl declarations in mfobjects.h, mftransform.h and ICodecAPIVtbl in strmif.h.
// COM references are raw, owned references unless explicitly passed as arguments.
internal static unsafe class EncoderNative
{
    internal static readonly Guid Video = new("73646976-0000-0010-8000-00aa00389b71");
    internal static readonly Guid Nv12 = new("3231564e-0000-0010-8000-00aa00389b71");
    internal static readonly Guid Avc = new("34363248-0000-0010-8000-00aa00389b71");
    internal static readonly Guid Hevc = new("43564548-0000-0010-8000-00aa00389b71");
    internal static readonly Guid EventGenerator = new("2cd0bd52-bcd5-4b89-b62c-eadc0c031e7d");
    internal static readonly Guid CodecApi = new("901db4c7-31ce-41a2-85dc-8fa0bf41b8da");
    internal static readonly Guid FrameSize = new("1652c33d-d6b2-4012-b834-72030849a37d");
    internal static readonly Guid Subtype = new("f7e34c9a-42e8-4714-b74b-cb29d72c35e5");
    internal const int StreamChange = unchecked((int)0xc00d6d61);

    [StructLayout(LayoutKind.Sequential)]
    internal struct StreamFormat { public Guid Major, Subtype; }

    [StructLayout(LayoutKind.Sequential)]
    internal struct InputInfo { public long MaxLatency; public uint Flags, Size, LookAhead, Alignment; }

    [StructLayout(LayoutKind.Sequential)]
    internal struct OutputInfo { public uint Flags, Size, Alignment; }

    [StructLayout(LayoutKind.Sequential)]
    internal struct Output { public uint Id; public nint Sample; public uint Status; public nint Events; }

    [StructLayout(LayoutKind.Explicit, Size = 24)]
    private struct Variant
    {
        [FieldOffset(0)] public ushort Type;
        [FieldOffset(8)] public uint Value;
    }

    [DllImport("ole32.dll")] internal static extern int CoInitializeEx(nint reserved, uint flags);
    [DllImport("ole32.dll")] internal static extern void CoUninitialize();
    [DllImport("mfplat.dll")] internal static extern int MFStartup(uint version, uint flags);
    [DllImport("mfplat.dll")] internal static extern int MFShutdown();
    [DllImport("mfplat.dll")] internal static extern int MFTEnumEx(Guid category, uint flags, in StreamFormat input,
        in StreamFormat output, out nint activations, out uint count);
    [DllImport("mfplat.dll")] internal static extern int MFCreateMediaType(out nint type);
    [DllImport("mfplat.dll")] internal static extern int MFCreateSample(out nint sample);
    [DllImport("mfplat.dll")] private static extern int MFCreateAlignedMemoryBuffer(uint bytes, uint mask, out nint buffer);

    internal static void Check(int hr)
    {
        if (hr < 0) Marshal.ThrowExceptionForHR(hr, -1);
    }

    private static void* Slot(nint obj, int index) => obj != 0
        ? (*(void***)obj)[index] : throw new InvalidOperationException("Missing Media Foundation object.");

    internal static void Release(ref nint obj)
    {
        nint p = obj;
        obj = 0;
        if (p != 0) ((delegate* unmanaged[Stdcall]<nint, uint>)Slot(p, 2))(p);
    }

    internal static nint Query(nint obj, Guid iid, bool optional = false)
    {
        nint result = 0;
        int hr = ((delegate* unmanaged[Stdcall]<nint, Guid*, nint*, int>)Slot(obj, 0))(obj, &iid, &result);
        if (!optional) Check(hr);
        return hr >= 0 ? result : 0;
    }

    internal static nint Activate(nint activation)
    {
        Guid iid = new("bf94c121-5b05-4e6f-8000-ba598961414d"); // IMFTransform
        nint transform = 0;
        Check(((delegate* unmanaged[Stdcall]<nint, Guid*, nint*, int>)Slot(activation, 33))(activation, &iid, &transform));
        return transform;
    }

    internal static void ShutdownObject(nint activation) =>
        _ = ((delegate* unmanaged[Stdcall]<nint, int>)Slot(activation, 34))(activation);

    // IMFAttributes. Media types and samples derive from this interface.
    internal static void SetUInt(nint obj, Guid key, uint value) =>
        Check(((delegate* unmanaged[Stdcall]<nint, Guid*, uint, int>)Slot(obj, 21))(obj, &key, value));

    internal static void SetRatio(nint obj, Guid key, int high, int low) =>
        Check(((delegate* unmanaged[Stdcall]<nint, Guid*, ulong, int>)Slot(obj, 22))(obj, &key,
            ((ulong)(uint)high << 32) | (uint)low));

    internal static void SetGuid(nint obj, Guid key, Guid value) =>
        Check(((delegate* unmanaged[Stdcall]<nint, Guid*, Guid*, int>)Slot(obj, 24))(obj, &key, &value));

    internal static bool Matches(nint type, Guid subtype, int width, int height)
    {
        Guid key = Subtype, found = default;
        if (((delegate* unmanaged[Stdcall]<nint, Guid*, Guid*, int>)Slot(type, 10))(type, &key, &found) < 0 ||
            found != subtype) return false;
        key = FrameSize;
        ulong size = 0;
        return ((delegate* unmanaged[Stdcall]<nint, Guid*, ulong*, int>)Slot(type, 8))(type, &key, &size) >= 0 &&
            size == (((ulong)(uint)width << 32) | (uint)height);
    }

    internal static byte[] SequenceHeader(nint type)
    {
        Guid key = new("3c036de7-3ad0-4c9e-9216-ee6d6ac21cb3");
        uint bytes = 0;
        if (((delegate* unmanaged[Stdcall]<nint, Guid*, uint*, int>)Slot(type, 14))(type, &key, &bytes) < 0 ||
            bytes is 0 or > 65536) return [];
        var data = new byte[bytes];
        fixed (byte* p = data)
            Check(((delegate* unmanaged[Stdcall]<nint, Guid*, byte*, uint, uint*, int>)Slot(type, 15))
                (type, &key, p, bytes, null));
        return data;
    }

    // Codec properties are hints. Device drivers need not implement every ICodecAPI key.
    internal static void CodecUInt(nint api, Guid key, uint value)
    {
        if (api == 0) return;
        var variant = new Variant { Type = 19 /* VT_UI4 */, Value = value };
        _ = ((delegate* unmanaged[Stdcall]<nint, Guid*, Variant*, int>)Slot(api, 9))(api, &key, &variant);
    }

    // IMFTransform
    internal static (uint, uint) StreamIds(nint transform)
    {
        uint inputs = 0, outputs = 0;
        Check(((delegate* unmanaged[Stdcall]<nint, uint*, uint*, int>)Slot(transform, 4))
            (transform, &inputs, &outputs));
        if (inputs != 1 || outputs != 1) throw new NotSupportedException("Expected a single-stream video encoder.");
        uint source = 0, sink = 0;
        int hr = ((delegate* unmanaged[Stdcall]<nint, uint, uint*, uint, uint*, int>)Slot(transform, 5))
            (transform, 1, &source, 1, &sink);
        if (hr == unchecked((int)0x80004001)) return (0, 0); // E_NOTIMPL means sequential stream IDs.
        Check(hr);
        return (source, sink);
    }

    internal static InputInfo GetInputInfo(nint m, uint id)
    {
        InputInfo info = default;
        Check(((delegate* unmanaged[Stdcall]<nint, uint, InputInfo*, int>)Slot(m, 6))(m, id, &info));
        return info;
    }

    internal static OutputInfo GetOutputInfo(nint m, uint id)
    {
        OutputInfo info = default;
        Check(((delegate* unmanaged[Stdcall]<nint, uint, OutputInfo*, int>)Slot(m, 7))(m, id, &info));
        return info;
    }

    internal static void UnlockAsync(nint m)
    {
        nint attrs = 0;
        Check(((delegate* unmanaged[Stdcall]<nint, nint*, int>)Slot(m, 8))(m, &attrs));
        try { SetUInt(attrs, new("e5666d6b-3422-4eb6-a421-da7db1f8e207"), 1); }
        finally { Release(ref attrs); }
    }

    internal static nint AvailableOutput(nint m, uint id, uint index)
    {
        nint type = 0;
        Check(((delegate* unmanaged[Stdcall]<nint, uint, uint, nint*, int>)Slot(m, 14))(m, id, index, &type));
        return type;
    }

    internal static void SetType(nint m, bool output, uint id, nint type) =>
        Check(((delegate* unmanaged[Stdcall]<nint, uint, nint, uint, int>)Slot(m, output ? 16 : 15))(m, id, type, 0));

    internal static nint CurrentOutput(nint m, uint id)
    {
        nint type = 0;
        Check(((delegate* unmanaged[Stdcall]<nint, uint, nint*, int>)Slot(m, 18))(m, id, &type));
        return type;
    }

    internal static int Message(nint m, uint kind) =>
        ((delegate* unmanaged[Stdcall]<nint, uint, nuint, int>)Slot(m, 23))(m, kind, 0);

    internal static void ProcessInput(nint m, uint id, nint sample) =>
        Check(((delegate* unmanaged[Stdcall]<nint, uint, nint, uint, int>)Slot(m, 24))(m, id, sample, 0));

    internal static int ProcessOutput(nint m, ref Output output)
    {
        uint status = 0;
        fixed (Output* data = &output)
            return ((delegate* unmanaged[Stdcall]<nint, uint, uint, Output*, uint*, int>)Slot(m, 25))
                (m, 0, 1, data, &status);
    }

    // IMFMediaEventGenerator.GetEvent(MF_EVENT_FLAG_NO_WAIT), IMFMediaEvent.GetType / GetStatus.
    internal static uint? NextEvent(nint events)
    {
        nint ev = 0;
        int hr = ((delegate* unmanaged[Stdcall]<nint, uint, nint*, int>)Slot(events, 3))(events, 1, &ev);
        if (hr == unchecked((int)0xc00d3e80)) return null; // MF_E_NO_EVENTS_AVAILABLE
        Check(hr);
        try
        {
            uint kind = 0;
            int status = 0;
            Check(((delegate* unmanaged[Stdcall]<nint, uint*, int>)Slot(ev, 33))(ev, &kind));
            Check(((delegate* unmanaged[Stdcall]<nint, int*, int>)Slot(ev, 35))(ev, &status));
            Check(status);
            if (kind == 1) throw new InvalidOperationException("Media Foundation encoder error.");
            return kind;
        }
        finally { Release(ref ev); }
    }

    // IMFSample and IMFMediaBuffer
    internal static nint NewBuffer(uint bytes, uint alignment)
    {
        if (bytes is 0 or > 32*1024*1024 || alignment > 4096) throw new InvalidDataException("Encoder buffer limits.");
        // The aligned buffer API takes a mask, while MFT stream info specifies bytes.
        uint mask = 63;
        while (mask + 1 < alignment) mask = mask * 2 + 1;
        Check(MFCreateAlignedMemoryBuffer(bytes, mask, out nint buffer));
        return buffer;
    }

    internal static void Stamp(nint sample, long time, long duration)
    {
        Check(((delegate* unmanaged[Stdcall]<nint, long, int>)Slot(sample, 36))(sample, time));
        Check(((delegate* unmanaged[Stdcall]<nint, long, int>)Slot(sample, 38))(sample, duration));
    }

    internal static long SampleTime(nint sample)
    {
        long time = 0;
        Check(((delegate* unmanaged[Stdcall]<nint, long*, int>)Slot(sample, 35))(sample, &time));
        return time;
    }

    internal static void Attach(nint sample, nint buffer) =>
        Check(((delegate* unmanaged[Stdcall]<nint, nint, int>)Slot(sample, 42))(sample, buffer));

    internal static void SetLength(nint buffer, uint bytes) =>
        Check(((delegate* unmanaged[Stdcall]<nint, uint, int>)Slot(buffer, 6))(buffer, bytes));

    internal static Span<byte> Lock(nint buffer, bool write)
    {
        byte* data = null;
        uint max = 0, current = 0;
        Check(((delegate* unmanaged[Stdcall]<nint, byte**, uint*, uint*, int>)Slot(buffer, 3))
            (buffer, &data, &max, &current));
        if (data == null || current > max || max > int.MaxValue)
        {
            Unlock(buffer);
            throw new InvalidDataException("Invalid media buffer.");
        }
        return new Span<byte>(data, (int)(write ? max : current));
    }

    internal static void Unlock(nint buffer) =>
        Check(((delegate* unmanaged[Stdcall]<nint, int>)Slot(buffer, 4))(buffer));

    internal static byte[] ReadSample(nint sample)
    {
        nint buffer = 0;
        Check(((delegate* unmanaged[Stdcall]<nint, nint*, int>)Slot(sample, 41))(sample, &buffer));
        try
        {
            var data = Lock(buffer, false);
            try
            {
                if (data.Length is 0 or > 1048576) throw new InvalidDataException("Invalid video access unit size.");
                return data.ToArray();
            }
            finally { Unlock(buffer); }
        }
        finally { Release(ref buffer); }
    }
}
