using System.IO;

namespace UltimateRemote;

internal sealed record FfmpegLocation(string Path, string Source, bool Manual = false)
{
    // Elevated hosts require this session's file picker approval for the exact target.
    internal string? ForLaunch(bool elevated, string? approved) =>
        !elevated || (Manual && string.Equals(Path, approved, StringComparison.Ordinal)) ? Path : null;
}

internal static class FfmpegLocator
{
    private const string Exe = "ffmpeg.exe";

    internal static FfmpegLocation? Find(string? manual) =>
        Find(manual, AppContext.BaseDirectory, Environment.GetEnvironmentVariable("PATH"),
             Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
             Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles));

    // No shell, executable probes, current-directory lookup or recursive disk search.
    internal static FfmpegLocation? Find(string? manual, string appDirectory, string? searchPath,
        string localAppData, string programFiles)
    {
        if (Selected(manual) is { } selected) return selected;
        string[] winget = [Path.Join(localAppData, "Microsoft", "WinGet"), Path.Join(programFiles, "WinGet")];
        foreach (string root in winget)
            if (In(Path.Join(root, "Links"), "WinGet") is { } link) return link;

        foreach (string item in (searchPath ?? "").Split(Path.PathSeparator, StringSplitOptions.RemoveEmptyEntries))
        {
            string dir = Environment.ExpandEnvironmentVariables(item.Trim().Trim('"'));
            if (In(dir, "PATH") is { } onPath) return onPath;
        }

        // A running app may have inherited PATH before installation. WinGet can also
        // extract a portable ZIP without creating a Links entry.
        foreach (string root in winget)
        {
            foreach (var package in Folders(Path.Join(root, "Packages"), "*.FFmpeg*"))
            {
                if (!InFamily(package.Name, "Gyan.FFmpeg") && !InFamily(package.Name, "BtbN.FFmpeg")) continue;
                if (InBuild(package.FullName) is { } direct) return direct;
                foreach (var build in Folders(package.FullName, "ffmpeg*"))
                    if (InBuild(build.FullName) is { } nested) return nested;
            }
        }

        return In(appDirectory, "App folder")
            ?? In(Path.Join(appDirectory, "ffmpeg", "bin"), "App folder")
            ?? In(Path.Join(programFiles, "ffmpeg", "bin"), "Program Files")
            ?? In(Path.Join(Path.GetDirectoryName(programFiles), "ffmpeg", "bin"), "Local installation");
    }

    private static bool InFamily(string name, string id) =>
        name.StartsWith(id, StringComparison.OrdinalIgnoreCase) &&
        (name.Length == id.Length || name[id.Length] is '.' or '_');

    private static FfmpegLocation? InBuild(string folder) =>
        In(Path.Join(folder, "bin"), "WinGet") ?? In(folder, "WinGet");

    private static FfmpegLocation? In(string folder, string source) =>
        LocalFile(Path.Join(folder, Exe)) is { } path ? new(path, source) : null;

    internal static FfmpegLocation? Selected(string? file) =>
        LocalFile(file) is { } path ? new(path, "Manual", true) : null;

    private static bool Unavailable(Exception e) => e is IOException or UnauthorizedAccessException
        or ArgumentException or NotSupportedException or System.Security.SecurityException;

    private static DirectoryInfo[] Folders(string root, string pattern)
    {
        try
        {
            if (!LocalDirectory(root)) return [];
            var options = new EnumerationOptions {
                IgnoreInaccessible = true, AttributesToSkip = FileAttributes.ReparsePoint,
                MatchCasing = MatchCasing.CaseInsensitive
            };
            return new DirectoryInfo(root).EnumerateDirectories(pattern, options)
                .OrderByDescending(d => d.LastWriteTimeUtc)
                .ThenBy(d => d.Name, StringComparer.OrdinalIgnoreCase).ToArray();
        }
        catch (Exception ex) when (Unavailable(ex)) { return []; }
    }

    private static bool LocalDirectory(string path)
    {
        if (!Path.IsPathFullyQualified(path)) return false;
        if (OperatingSystem.IsWindows() && (!char.IsAsciiLetter(path[0]) || path[1] != ':' ||
            new DriveInfo(path[..3]).DriveType != DriveType.Fixed)) return false;

        // Walk from the root down so a directory junction cannot redirect the search.
        var parents = new Stack<DirectoryInfo>();
        for (var dir = new DirectoryInfo(path); dir != null; dir = dir.Parent) parents.Push(dir);
        foreach (var dir in parents)
            if ((dir.Attributes & (FileAttributes.Directory | FileAttributes.ReparsePoint)) != FileAttributes.Directory)
                return false;
        return true;
    }

    private static string? LocalFile(string? file)
    {
        try
        {
            // Resolve WinGet file links one hop at a time. Reject broken or looping
            // aliases and check locality before touching each target.
            for (int hop = 0; hop < 8 && !string.IsNullOrWhiteSpace(file); hop++)
            {
                if (!Path.IsPathFullyQualified(file)) return null;
                var info = new FileInfo(file);
                if (!info.Name.Equals(Exe, StringComparison.OrdinalIgnoreCase) ||
                    info.DirectoryName is not { } dir || !LocalDirectory(dir)) return null;
                if (info.LinkTarget is { } target)
                {
                    if (Path.IsPathRooted(target) && !Path.IsPathFullyQualified(target)) return null;
                    file = Path.GetFullPath(target, dir);
                    continue;
                }
                if (!info.Exists || (info.Attributes & FileAttributes.ReparsePoint) != 0) return null;
                // Filter out empty files and scripts without running an unknown binary.
                using var input = File.OpenRead(info.FullName);
                return input.ReadByte() == 'M' && input.ReadByte() == 'Z' ? info.FullName : null;
            }
        }
        catch (Exception ex) when (Unavailable(ex)) { }
        return null;
    }
}
