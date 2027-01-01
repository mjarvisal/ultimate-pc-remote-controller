using UltimateRemote;

internal static class EncoderChecks
{
    internal static void Run()
    {
        int count = 0;
        void Require(bool ok)
        {
            if (!ok) throw new Exception($"Encoder check {count + 1} failed.");
            count++;
        }
        byte[] white = [255, 255, 255, 0], black = [0, 0, 0, 0], red = [0, 0, 255, 0];
        byte[] frame = new byte[6];
        EncoderFrame.ToNv12([..white, ..black, 0, 0, 0, 0, ..black, ..white], 12, 2, 2, frame);
        Require(frame.SequenceEqual(new byte[] { 235, 16, 16, 235, 128, 128 }));
        EncoderFrame.ToNv12([..white, ..white, ..black, ..black], -8, 2, 2, frame);
        Require(frame.SequenceEqual(new byte[] { 16, 16, 235, 235, 128, 128 }));
        EncoderFrame.ToNv12([..red, ..red, ..red, ..red], 8, 2, 2, frame);
        Require(frame.SequenceEqual(new byte[] { 63, 63, 63, 63, 102, 240 }));
        try { EncoderFrame.ToNv12([..red, ..red], 8, 2, 2, frame); Require(false); }
        catch (ArgumentException) { count++; }

        foreach (bool hevc in new[] { false, true })
        {
            var codec = new EncoderFrame(hevc);
            byte[] header = hevc ? [0,0,0,1,64,1,0,0,0,1,66,1,0,0,0,1,68,1] : [0,0,0,1,103,1,0,0,0,1,104,1];
            byte[] key = [0,0,1,(byte)(hevc ? 38 : 101),1,0,0,3,1];
            byte[] delta = [0,0,0,1,(byte)(hevc ? 2 : 65),1];
            try { codec.Package(key, out _); Require(false); }
            catch (InvalidDataException) { count++; }
            codec.Header(header);
            byte[] complete = codec.Package(key, out bool randomAccess);
            Require(randomAccess && complete.SequenceEqual(header.Concat(key)));
            Require(EncoderFrame.IsKeyFrame(complete, hevc));
            Require(ReferenceEquals(complete, codec.Package(complete, out _)));
            Require(ReferenceEquals(delta, codec.Package(delta, out randomAccess)) && !randomAccess);
            Require(!EncoderFrame.IsKeyFrame(delta, hevc));
            try { codec.Package([0,0,1], out _); Require(false); }
            catch (InvalidDataException) { count++; }
        }
        Console.WriteLine($"{count} NV12 and Annex B encoder checks passed.");
    }
}
