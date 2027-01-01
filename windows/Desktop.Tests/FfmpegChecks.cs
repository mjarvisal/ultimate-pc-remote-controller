using System.Buffers.Binary;
using System.Diagnostics;
using UltimateRemote;

internal static class FfmpegChecks
{
    internal static void Run()
    {
        int count = 0;
        void Require(bool ok, string description)
        {
            if (!ok) throw new Exception($"FFmpeg check failed: {description}");
            count++;
        }
        void Reject(byte[] bytes, bool truncated = false)
        {
            try { FfmpegEncoder.ReadFrame(new MemoryStream(bytes), true); }
            catch (InvalidDataException) { count++; return; }
            catch (EndOfStreamException) when (truncated) { count++; return; }
            throw new Exception("Invalid AVI data accepted.");
        }
        static byte[] Size(uint value)
        {
            byte[] bytes = new byte[4];
            BinaryPrimitives.WriteUInt32LittleEndian(bytes, value);
            return bytes;
        }

        // Non-seekable AVI. Both JUNK and the first video packet have a pad byte.
        byte[] riff = [.."RIFF"u8, ..Size(uint.MaxValue), .."AVI "u8];
        byte[] header = [..riff, .."LIST"u8, ..Size(4), .."hdrlJUNK"u8, ..Size(1), 0, 0,
            .."LIST"u8, ..Size(uint.MaxValue), .."movi"u8];
        byte[] first = [..header, .."00dc"u8, ..Size(5), 0, 0, 1, 101, 42, 0];
        using var stream = new MemoryStream([..first, .."00dc"u8, ..Size(4), 0, 0, 1, 65]);
        Require(FfmpegEncoder.ReadFrame(stream, true).SequenceEqual<byte>([0, 0, 1, 101, 42]), "odd payload");
        Require(FfmpegEncoder.ReadFrame(stream, false).SequenceEqual<byte>([0, 0, 1, 65]), "next payload");
        Require(stream.Position == stream.Length, "frame boundaries");
        Reject([.."NOPE"u8, ..first[4..]]);
        Reject([..riff, .."JUNK"u8, ..Size(65537)]);
        byte[] junk = [.."JUNK"u8, ..Size(33000), ..new byte[33000]];
        Reject([..riff, ..junk, ..junk, ..first[riff.Length..]]);
        Reject([..header, .."01wb"u8, ..Size(2), 1, 2]);
        Reject([..header, .."00dc"u8, ..Size(0)]);
        Reject([..header, .."00dc"u8, ..Size(1048545)]);
        Reject(first[..^2], truncated: true);
        Console.WriteLine($"{count} FFmpeg framing checks passed.");

        if (Environment.GetEnvironmentVariable("ULTIMATE_REMOTE_FFMPEG") is not { Length: > 0 } path) return;
        Require(Path.IsPathFullyQualified(path), "set ULTIMATE_REMOTE_FFMPEG to an absolute executable path");
        foreach (bool hevc in new[] { false, true })
        foreach (var (width, height) in new[] { (160, 90), (96, 128) })
        {
            using var encoder = new FfmpegEncoder(path, hevc, width, height, 10, 2000);
            using var packets = new MemoryStream();
            int pixels = width * height;
            byte[] nv12 = new byte[pixels * 3 / 2], levels = [32, 96, 208, 64];
            nv12.AsSpan(pixels).Fill(128);
            for (int i = 0; i < levels.Length; ++i)
            {
                nv12.AsSpan(0, pixels).Fill(levels[i]);
                byte[] frame = encoder.Encode(nv12, out bool key);
                Require(key == EncoderFrame.IsKeyFrame(frame, hevc) && (i > 0 || key), "keyframe on restart");
                packets.Write(frame);
            }
            byte[] decoded = Decode(path, hevc, packets.ToArray());
            Require(decoded.Length == levels.Length * nv12.Length, "decoded picture count and size");
            for (int i = 0; i < levels.Length; ++i)
                Require(Math.Abs(decoded[i * nv12.Length + pixels / 2] - levels[i]) <= 4, "decoded luminance order");
        }
        Console.WriteLine("FFmpeg H.264 and HEVC round trips passed at both sizes.");
    }

    private static byte[] Decode(string path, bool hevc, byte[] packets)
    {
        var start = new ProcessStartInfo(path)
        {
            UseShellExecute = false, RedirectStandardInput = true, RedirectStandardOutput = true,
            ArgumentList = { "-v", "error", "-xerror", "-threads", "1", "-f", hevc ? "hevc" : "h264",
                "-i", "pipe:0", "-threads", "1", "-pix_fmt", "yuv420p", "-f", "rawvideo", "pipe:1" }
        };
        using var process = Process.Start(start)!;
        using var output = new MemoryStream();
        async Task Write()
        {
            await process.StandardInput.BaseStream.WriteAsync(packets);
            process.StandardInput.Close();
        }
        try
        {
            Task.WhenAll(process.StandardOutput.BaseStream.CopyToAsync(output), Write(), process.WaitForExitAsync())
                .WaitAsync(TimeSpan.FromSeconds(8)).GetAwaiter().GetResult();
            if (process.ExitCode != 0) throw new Exception("FFmpeg decoder failed.");
            return output.ToArray();
        }
        finally { if (!process.HasExited) process.Kill(); }
    }
}
