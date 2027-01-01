using UltimateRemote;

internal static class FfmpegLocatorChecks
{
    internal static void Run()
    {
        int count = 0;
        var root = Directory.CreateTempSubdirectory("remote-ffmpeg-");
        string app = Path.Combine(root.FullName, "Desktop");
        string local = Path.Combine(root.FullName, "Local AppData");
        string programs = Path.Combine(root.FullName, "Program Files");
        string userWinget = Path.Combine(local, "Microsoft", "WinGet");
        string machineWinget = Path.Combine(programs, "WinGet");

        static string Install(string directory)
        {
            Directory.CreateDirectory(directory);
            string path = Path.Combine(directory, "ffmpeg.exe");
            File.WriteAllBytes(path, new byte[] { 0x4D, 0x5A, 1, 2 });
            return path;
        }

        void Require(bool ok, string description)
        {
            if (!ok) throw new Exception($"FFmpeg discovery failed for {description}.");
            count++;
        }

        void Check(string description, string? expected, string? manual = null, string? path = null)
        {
            var found = FfmpegLocator.Find(manual, app, path, local, programs);
            Require(expected == null ? found == null :
                found is { } result && result.Path == expected && result.Manual == (manual == expected) &&
                !string.IsNullOrWhiteSpace(result.Source), $"{description} (expected {expected}, got {found})");
        }

        try
        {
            Check("empty installation", null);
            string custom = Install(Path.Combine(root.FullName, "My tools"));
            string directory = Path.GetDirectoryName(custom)!;
            string relative = Path.GetRelativePath(Environment.CurrentDirectory, directory);
            if (!Path.IsPathFullyQualified(relative))
                Check("relative entries ignored", null, Path.Combine(relative, "ffmpeg.exe"), relative);
            string search = string.Join(Path.PathSeparator, "", "invalid\0path", "relative", $"\"{directory}\"");
            Check("quoted PATH after malformed entries", custom, path: search);
            string beside = Install(app);
            Check("beside desktop host", beside);
            Check("manual override", custom, custom);

            var selected = FfmpegLocator.Selected(custom)!;
            var detected = FfmpegLocator.Find(null, app, null, local, programs)!;
            Require(selected.ForLaunch(false, null) == custom, "standard user manual selection");
            Require(detected.ForLaunch(false, null) == beside, "standard user automatic selection");
            Require(selected.ForLaunch(true, null) == null, "saved path is not administrator approval");
            Require(selected.ForLaunch(true, beside) == null, "approval for a different file");
            Require(selected.ForLaunch(true, custom) == custom, "administrator approved this target");
            Require(detected.ForLaunch(true, null) == null, "unconfirmed automatic selection");
            Require(detected.ForLaunch(true, beside) == null, "automatic mode clears manual approval");
            File.Delete(custom);
            Check("missing manual override", beside, custom);
            File.WriteAllText(beside, "This is not a Windows executable.");
            Check("text file named ffmpeg.exe", null);
            File.Delete(beside);
            Directory.CreateDirectory(beside);
            Check("directory named ffmpeg.exe", null);
            string bundled = Install(Path.Combine(app, "ffmpeg", "bin"));
            Check("local ffmpeg/bin", bundled);
            File.Delete(bundled);
            string installed = Install(Path.Combine(programs, "ffmpeg", "bin"));
            Check("Program Files installation", installed);
            File.Delete(installed);
            string portable = Install(Path.Combine(root.FullName, "ffmpeg", "bin"));
            Check("drive-level installation", portable);
            File.Delete(portable);

            foreach (string winget in new[] { userWinget, machineWinget })
            {
                string link = Install(Path.Combine(winget, "Links"));
                Check("WinGet Links", link);
                File.Delete(link);
            }
            const string source = "_Microsoft.Winget.Source_8wekyb3d8bbwe";
            Install(Path.Combine(userWinget, "Packages", "Other.FFmpeg" + source, "ffmpeg-tools", "bin"));
            Check("unrelated package", null);
            Install(Path.Combine(userWinget, "Packages", "Gyan.FFmpegFake" + source, "bin"));
            Check("lookalike package", null);
            string full = Install(Path.Combine(userWinget, "Packages", "Gyan.FFmpeg" + source, "bin"));
            Check("WinGet full build", full);
            Check("saved path before WinGet", full, full, directory);
            File.Delete(full);
            string gyan = Path.Combine(userWinget, "Packages", "Gyan.FFmpeg.Essentials" + source);
            string old = Install(Path.Combine(gyan, "ffmpeg-8.1-essentials_build", "bin"));
            Check("per-user WinGet Essentials", old);
            File.Delete(old);
            string update = Install(Path.Combine(gyan, "ffmpeg-9.1-essentials_build", "bin"));
            Check("versioned package moved after upgrade", update, old);
            File.Delete(update);
            string btbn = Install(Path.Combine(machineWinget, "Packages", "BtbN.FFmpeg.GPL" + source,
                "ffmpeg-N-123073-win64-gpl", "bin"));
            Check("machine-wide WinGet BtbN", btbn);
            File.Delete(btbn);

            string alias = Path.Combine(userWinget, "Links", "ffmpeg.exe");
            string target = Install(Path.Combine(root.FullName, "Custom package root", "bin"));
            try { File.CreateSymbolicLink(alias, target); }
            catch (Exception ex) when (ex is UnauthorizedAccessException or IOException or PlatformNotSupportedException)
            {
                Console.WriteLine("Symbolic link creation unavailable. Skipping FFmpeg link checks.");
            }
            if (File.Exists(alias))
            {
                Check("WinGet alias resolves to its target", target);
                var manualLink = FfmpegLocator.Selected(alias)!;
                Require(manualLink.ForLaunch(true, target) == target, "administrator approved resolved target");
                Require(manualLink.ForLaunch(true, alias) == null, "alias alone cannot authorize an elevated target");
                string redirected = Install(Path.Combine(root.FullName, "Replacement", "bin"));
                File.Delete(alias);
                File.CreateSymbolicLink(alias, redirected);
                Require(FfmpegLocator.Selected(alias) is { } moved && moved.Path == redirected &&
                    moved.ForLaunch(true, target) == null, "approval does not follow a retargeted alias");
                File.Delete(redirected);
                Check("broken alias", null);
                File.CreateSymbolicLink(redirected, alias);
                Check("alias cycle", null);
            }
            Console.WriteLine($"{count} FFmpeg discovery checks passed.");
        }
        finally { root.Delete(recursive: true); }
    }
}
