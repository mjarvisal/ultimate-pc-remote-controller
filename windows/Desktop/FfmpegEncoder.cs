using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Text;
using static System.Buffers.Binary.BinaryPrimitives;

namespace UltimateRemote;

// One child per active video configuration, owned exclusively by the preview worker.
// A single pull must produce one complete access unit without feeding a second image.
internal sealed class FfmpegEncoder : IDisposable
{
    private readonly Process child;
    private readonly EncoderFrame accessUnits;
    private readonly int inputBytes;
    private bool first = true, disposed;

    internal static bool IsLocalExecutable(string path)
    {
        if (string.IsNullOrWhiteSpace(path) || !Path.IsPathFullyQualified(path)) return false;
        if (!OperatingSystem.IsWindows()) return true; // portable codec checks
        if (!char.IsAsciiLetter(path[0]) || path[1] != ':' ||
            !string.Equals(Path.GetFileName(path), "ffmpeg.exe", StringComparison.OrdinalIgnoreCase)) return false;
        try { return new DriveInfo(path[..3]).DriveType == DriveType.Fixed; }
        catch (IOException) { return false; }
    }

    internal FfmpegEncoder(string executable, bool hevc, int width, int height, int fps, int kbps)
    {
        if (!IsLocalExecutable(executable) || width is < 64 or > 2048 || height is < 64 or > 2048 ||
            ((width | height) & 1) != 0 || fps is < 5 or > 30 || kbps is < 500 or > 40000)
            throw new ArgumentException("Invalid FFmpeg executable or preview settings.");

        inputBytes = width * height * 3 / 2;
        accessUnits = new EncoderFrame(hevc);
        static string Number(int n) => n.ToString(CultureInfo.InvariantCulture);
        var start = new ProcessStartInfo(executable)
        {
            WorkingDirectory = Path.GetDirectoryName(executable)!,
            UseShellExecute = false, CreateNoWindow = true,
            RedirectStandardInput = true, RedirectStandardOutput = true, RedirectStandardError = true,
            StandardInputEncoding = new UTF8Encoding(false)
        };
        start.Environment.Remove("FFREPORT");
        // AVI gives each stdout packet an explicit size. No parsing pipe read boundaries,
        // waiting for the next start code, temporary files or network output.
        string[] args = [
            "-hide_banner", "-loglevel", "error", "-nostdin", "-probesize", "32", "-analyzeduration", "0",
            "-f", "rawvideo", "-pixel_format", "nv12", "-video_size", $"{Number(width)}x{Number(height)}",
            "-framerate", Number(fps), "-threads", "1", "-i", "pipe:0",
            "-an", "-filter_threads", "1", "-pix_fmt", "yuv420p", "-color_range", "tv",
            "-colorspace", "bt709", "-color_primaries", "bt709", "-color_trc", "bt709",
            "-c:v", hevc ? "libx265" : "libx264", "-preset", "ultrafast", "-tune", "zerolatency",
            "-threads", "2", "-b:v", Number(kbps * 1000), "-maxrate", Number(kbps * 1000),
            "-bufsize", Number(kbps * 500), "-g", Number(fps * 2), "-bf", "0",
            hevc ? "-x265-params" : "-x264-params",
            hevc ? "pools=none:wpp=0:frame-threads=1:log-level=error:repeat-headers=1:scenecut=0:bframes=0:rc-lookahead=0"
                 : "repeat-headers=1:scenecut=0:bframes=0:rc-lookahead=0",
            "-fps_mode", "passthrough", "-flush_packets", "1", "-f", "avi", "pipe:1"
        ];
        foreach (var arg in args) start.ArgumentList.Add(arg);
        child = Process.Start(start) ?? throw new IOException("Cannot start FFmpeg.");
        try
        {
            _ = child.StandardError.BaseStream.CopyToAsync(Stream.Null);
            if (OperatingSystem.IsWindows()) child.PriorityClass = ProcessPriorityClass.BelowNormal;
        }
        catch { Dispose(); throw; }
    }

    internal byte[] Encode(ReadOnlySpan<byte> nv12, out bool keyFrame)
    {
        ObjectDisposedException.ThrowIf(disposed, this);
        if (nv12.Length != inputBytes) throw new ArgumentException("Invalid NV12 frame length.");
        // Cancellation of a synchronous Windows pipe read/write requires closing
        // the other end. The watchdog never takes a host or capture lock.
        using var deadline = new CancellationTokenSource(first ? 1500 : 750);
        using var registration = deadline.Token.Register(Stop);
        var input = child.StandardInput.BaseStream;
        input.Write(nv12);
        input.Flush();
        var data = ReadFrame(child.StandardOutput.BaseStream, first);
        var packet = accessUnits.Package(data, out keyFrame);
        if (first && !keyFrame) throw new InvalidDataException("FFmpeg started without a keyframe.");
        first = false;
        return packet;
    }

    internal static byte[] ReadFrame(Stream stream, bool first)
    {
        Span<byte> header = stackalloc byte[12];
        if (first)
        {
            stream.ReadExactly(header);
            if (!header[..4].SequenceEqual("RIFF"u8) || !header[8..].SequenceEqual("AVI "u8))
                throw new InvalidDataException("Missing FFmpeg AVI header.");
            // Non-seekable AVI uses unknown RIFF and movi sizes. Skip only bounded,
            // word-aligned top-level chunks before the first video packet.
            Span<byte> scratch = stackalloc byte[512];
            int budget = 65536;
            while (true)
            {
                stream.ReadExactly(header[..8]);
                uint size = ReadUInt32LittleEndian(header[4..]);
                bool list = header[..4].SequenceEqual("LIST"u8);
                if (list)
                {
                    if (size < 4) throw new InvalidDataException("Truncated AVI list.");
                    stream.ReadExactly(header[8..]);
                    if (header[8..].SequenceEqual("movi"u8)) break;
                }
                if (size > budget - 8) throw new InvalidDataException("Oversized AVI header.");
                int padded = (int)(size + (size & 1));
                budget -= 8 + padded;
                for (int left = padded - (list ? 4 : 0); left > 0; left -= scratch.Length)
                    stream.ReadExactly(scratch[..Math.Min(left, scratch.Length)]);
            }
        }

        stream.ReadExactly(header[..8]);
        uint length = ReadUInt32LittleEndian(header[4..]);
        if (!header[..4].SequenceEqual("00dc"u8) || length is 0 or > PreviewJob.MaxImageBytes)
            throw new InvalidDataException("Invalid FFmpeg video packet.");
        var payload = new byte[length];
        stream.ReadExactly(payload);
        if ((length & 1) != 0) stream.ReadExactly(header[..1]);
        return payload;
    }

    private void Stop()
    {
        try { if (!child.HasExited) child.Kill(); }
        catch (InvalidOperationException) { }
        catch (System.ComponentModel.Win32Exception) { }
    }

    public void Dispose()
    {
        if (disposed) return;
        disposed = true;
        // Process.Dispose leaves redirected streams open once accessed. Close
        // all three even if a broken pipe throws during teardown.
        using var process = child;
        using var input = child.StandardInput;
        using var output = child.StandardOutput;
        using var error = child.StandardError;
        Stop();
        child.WaitForExit(200);
    }
}
