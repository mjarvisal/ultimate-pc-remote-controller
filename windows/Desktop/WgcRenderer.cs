using System.Drawing;
using System.Drawing.Imaging;
using System.IO;
using System.Runtime.InteropServices;
using Windows.Graphics.DirectX.Direct3D11;
using WinRT;

namespace UltimateRemote;

// Small Win32 interop layer for a single D3D11 device. Crop into a GPU
// texture. If scaling is needed Direct2D samples it on that same device.
// Only the final, bounded BGRA image crosses into CPU memory.
internal sealed unsafe partial class WgcCapture
{
    private nint device, context, factory;
    private nint cropped, scaled, staging, target, sharedBitmap;
    private Size sourceSize, outputSize;
    private static readonly Guid SurfaceId = new("CAFCB56C-6AC3-4889-BF47-9E23BBD260EC");
    private const int Bgra = 87; // DXGI_FORMAT_B8G8R8A8_UNORM

    [StructLayout(LayoutKind.Sequential)]
    private struct TextureDesc
    {
        public int Width, Height, MipLevels, ArraySize, Format, Count, Quality, Usage, Bind, Cpu, Misc;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct Box
    {
        public int Left, Top, Front, Right, Bottom, Back;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct Mapped
    {
        public byte* Bits;
        public uint Pitch, DepthPitch;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct BitmapProperties
    {
        internal int Format, Alpha;
        internal float DpiX, DpiY;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct TargetProperties
    {
        internal int Type;
        internal BitmapProperties Bitmap;
        internal int Usage, MinLevel;
    }

    // ABI slots are the SDK vtable indices, including all inherited entries.
    private static nint Slot(nint obj, int index) => obj != 0 ? (*(nint**)obj)[index] :
        throw new InvalidOperationException("Missing graphics interface.");
    private static void Check(int hr) => Marshal.ThrowExceptionForHR(hr);
    private static nint Query(nint obj, Guid iid)
    {
        Check(Marshal.QueryInterface(obj, in iid, out nint result));
        return result;
    }

    private static void Release(ref nint reference)
    {
        if (reference == 0) return;
        Marshal.Release(reference);
        reference = 0;
    }

    private IDirect3DDevice CreateDevice()
    {
        // D3D_DRIVER_TYPE_HARDWARE, D3D11_CREATE_DEVICE_BGRA_SUPPORT, D3D11_SDK_VERSION
        Check(D3D11CreateDevice(0, 1, 0, 0x20, 0, 0, 7, out device, 0, out context));
        var multithread = Query(context, new Guid("9B7E4E00-342C-4106-A19F-4F2704F689F0"));
        try
        {
            var setMultithreadProtected = (delegate* unmanaged[Stdcall]<nint, int, int>)Slot(multithread, 5);
            _ = setMultithreadProtected(multithread, 1);
        }
        finally { Release(ref multithread); }

        var dxgi = Query(device, new Guid("54EC77FA-1377-44E6-8C32-88FD5F44C84C"));
        nint runtime = 0;
        try
        {
            Check(CreateDirect3D11DeviceFromDXGIDevice(dxgi, out runtime));
            return MarshalInterface<IDirect3DDevice>.FromAbi(runtime);
        }
        finally { Release(ref runtime); Release(ref dxgi); }
    }

    private nint Texture(Size size, int bind, bool readback = false)
    {
        var desc = new TextureDesc
        {
            Width = size.Width, Height = size.Height, Format = Bgra,
            ArraySize = 1, MipLevels = 1, Count = 1,
            Usage = readback ? 3 : 0, Bind = bind, Cpu = readback ? 0x20000 : 0
        };
        nint texture = 0;
        var createTexture2D = (delegate* unmanaged[Stdcall]<nint, TextureDesc*, nint, nint*, int>)Slot(device, 5);
        Check(createTexture2D(device, &desc, 0, &texture));
        return texture;
    }

    private void Prepare(Size source, Size output)
    {
        if (output == outputSize && source == sourceSize) return;
        ReleaseBuffers();
        staging = Texture(output, 0, readback: true);
        if (source != output)
        {
            if (factory == 0)
            {
                Guid iid = new("06152247-6F50-465A-9245-118BFD3B6007"); // ID2D1Factory
                Check(D2D1CreateFactory(0, in iid, 0, out factory));
            }
            cropped = Texture(source, 0x08); // D3D11_BIND_SHADER_RESOURCE
            scaled = Texture(output, 0x20 | 0x08); // D3D11_BIND_RENDER_TARGET | shader resource
            var props = new BitmapProperties { Format = Bgra, Alpha = 3 /* IGNORE */, DpiX = 96, DpiY = 96 };
            var targetProps = new TargetProperties { Bitmap = props };
            var outputSurface = Query(scaled, SurfaceId);
            try
            {
                var createDxgiSurfaceRenderTarget =
                    (delegate* unmanaged[Stdcall]<nint, nint, TargetProperties*, nint*, int>)Slot(factory, 15);
                nint rt = 0;
                Check(createDxgiSurfaceRenderTarget(factory, outputSurface, &targetProps, &rt));
                target = rt;
            }
            finally { Release(ref outputSurface); }

            var sourceSurface = Query(cropped, SurfaceId);
            try
            {
                var createSharedBitmap =
                    (delegate* unmanaged[Stdcall]<nint, Guid*, nint, BitmapProperties*, nint*, int>)Slot(target, 6);
                nint bmp = 0;
                var iid = SurfaceId;
                Check(createSharedBitmap(target, &iid, sourceSurface, &props, &bmp));
                sharedBitmap = bmp;
            }
            finally { Release(ref sourceSurface); }
        }
        outputSize = output;
        sourceSize = source;
    }

    private void Render(IDirect3DSurface surface, Rectangle source, Size output)
    {
        var desc = surface.Description;
        if (desc.Width < source.Right || desc.Height < source.Bottom)
            throw new InvalidDataException("Display geometry changed.");
        if ((int)desc.Format != Bgra) throw new NotSupportedException("Unsupported capture format.");
        Prepare(source.Size, output);
        var access = Query(((IWinRTObject)surface).NativeObject.ThisPtr,
            new Guid("A9B3D012-3DF2-4EE3-B8D1-8695F457D3C1")); // IDirect3DDxgiInterfaceAccess
        nint texture = 0;
        try
        {
            Guid iid = new("6F15AAF2-D208-4E89-9AB4-489535D34F9C"); // ID3D11Texture2D
            var getInterface = (delegate* unmanaged[Stdcall]<nint, Guid*, nint*, int>)Slot(access, 3);
            Check(getInterface(access, &iid, &texture));
            var area = new Box { Left = source.Left, Top = source.Top, Right = source.Right, Bottom = source.Bottom, Back = 1 };
            var copySubresourceRegion =
                (delegate* unmanaged[Stdcall]<nint, nint, uint, uint, uint, uint, nint, uint, Box*, void>)Slot(context, 46);
            copySubresourceRegion(context, target == 0 ? staging : cropped, 0, 0, 0, 0, texture, 0, &area);
            if (target == 0) return;

            var beginDraw = (delegate* unmanaged[Stdcall]<nint, void>)Slot(target, 48);
            var drawBitmap = (delegate* unmanaged[Stdcall]<nint, nint, float*, float, int, nint, void>)Slot(target, 26);
            var endDraw = (delegate* unmanaged[Stdcall]<nint, nint, nint, int>)Slot(target, 49);
            float* dst = stackalloc float[] { 0, 0, output.Width, output.Height };
            beginDraw(target);
            drawBitmap(target, sharedBitmap, dst, 1f, 1 /* LINEAR */, 0);
            Check(endDraw(target, 0, 0));
            var copyResource = (delegate* unmanaged[Stdcall]<nint, nint, nint, void>)Slot(context, 47);
            copyResource(context, staging, scaled);
        }
        finally
        {
            Release(ref texture);
            Release(ref access);
            GC.KeepAlive(surface);
        }
    }

    private Bitmap ReadBack()
    {
        var map = (delegate* unmanaged[Stdcall]<nint, nint, uint, uint, uint, Mapped*, int>)Slot(context, 14);
        var unmap = (delegate* unmanaged[Stdcall]<nint, nint, uint, void>)Slot(context, 15);
        Mapped data = default;
        Check(map(context, staging, 0, 1 /* D3D11_MAP_READ */, 0, &data));
        try
        {
            int bytes = checked(outputSize.Width * 4);
            if (data.Bits == null || data.Pitch < bytes)
                throw new InvalidDataException("Invalid GPU readback stride.");
            var bitmap = new Bitmap(outputSize.Width, outputSize.Height, PixelFormat.Format32bppRgb);
            try
            {
                var bits = bitmap.LockBits(new Rectangle(Point.Empty, outputSize), ImageLockMode.WriteOnly, bitmap.PixelFormat);
                try
                {
                    if (Math.Abs(bits.Stride) < bytes) throw new InvalidDataException("Invalid bitmap stride.");
                    for (int row = 0; row < outputSize.Height; ++row)
                        Buffer.MemoryCopy(data.Bits + row * data.Pitch, (byte*)bits.Scan0 + row * bits.Stride, bytes, bytes);
                }
                finally { bitmap.UnlockBits(bits); }
                return bitmap;
            }
            catch { bitmap.Dispose(); throw; }
        }
        finally { unmap(context, staging, 0); }
    }

    private void ReleaseBuffers()
    {
        Release(ref sharedBitmap);
        Release(ref target);
        Release(ref scaled);
        Release(ref cropped);
        Release(ref staging);
        outputSize = sourceSize = Size.Empty;
    }

    private void ReleaseRenderer()
    {
        ReleaseBuffers();
        Release(ref factory);
        Release(ref context);
        Release(ref device);
    }

    [DllImport("d3d11.dll", ExactSpelling = true)]
    private static extern int D3D11CreateDevice(nint adapter, int driver, nint software, uint flags, nint levels,
        uint count, uint sdkVersion, out nint device, nint level, out nint context);
    [DllImport("d3d11.dll", ExactSpelling = true)]
    private static extern int CreateDirect3D11DeviceFromDXGIDevice(nint dxgi, out nint device);
    [DllImport("d2d1.dll", ExactSpelling = true)]
    private static extern int D2D1CreateFactory(int type, in Guid iid, nint options, out nint factory);
}
