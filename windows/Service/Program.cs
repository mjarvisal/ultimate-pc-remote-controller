using System.Diagnostics.Tracing;
using System.Security.Principal;
using System.ServiceProcess;

namespace UltimateRemote.Relay;

internal static class Program
{
    private static int Main(string[] args)
    {
        if (Environment.UserInteractive)
        {
            Console.Error.WriteLine("Start UltimateRemoteRelay with the Windows Service Control Manager as LocalService.");
            return 1;
        }
        using var service = new RelayService(args);
        ServiceBase.Run(service);
        return service.ExitCode;
    }
}

internal sealed class RelayService : ServiceBase
{
    private readonly string[] configuration;
    private readonly CancellationTokenSource stop = new();
    private Task? worker;
    private int disposed;

    public RelayService(string[] configuration)
    {
        this.configuration = configuration;
        ServiceName = "UltimateRemoteRelay";
        CanShutdown = CanStop = true;
        AutoLog = false;
    }

    protected override void OnStart(string[] args)
    {
        using var identity = WindowsIdentity.GetCurrent();
        if (identity.User?.IsWellKnown(WellKnownSidType.LocalServiceSid) != true)
        {
            ExitCode = 5;
            throw new UnauthorizedAccessException("Configure the relay service to use LocalService.");
        }
        if (args.Length != 0) throw new ArgumentException("Supply options in the registered service binary path.");
        RelayOptions options;
        try
        {
            options = RelayOptions.Parse(configuration);
            options.ValidateInterface();
        }
        catch
        {
            ExitCode = 87;
            RelayEvents.Log.Status("Invalid relay configuration or unavailable interface.");
            throw;
        }

        var relay = new TcpRelay(options, RelayEvents.Log.Status);
        worker = relay.Start(stop.Token); // Bind synchronously, before reporting RUNNING.
        _ = Observe(worker);
    }

    private async Task Observe(Task run)
    {
        try { await run.ConfigureAwait(false); }
        catch (Exception) when (!stop.IsCancellationRequested)
        {
            ExitCode = 1064;
            RelayEvents.Log.Status("Listener failed.");
            ThreadPool.QueueUserWorkItem(_ => Stop());
        }
        catch (Exception) when (stop.IsCancellationRequested) { }
    }

    protected override void OnStop()
    {
        stop.Cancel();
        try { worker?.WaitAsync(TimeSpan.FromSeconds(5)).GetAwaiter().GetResult(); }
        catch (Exception) { if (ExitCode == 0) ExitCode = 1064; }
        RelayEvents.Log.Status("Stopped.");
    }

    protected override void OnShutdown() => OnStop();

    protected override void Dispose(bool disposing)
    {
        if (disposing && Interlocked.Exchange(ref disposed, 1) == 0) { stop.Cancel(); stop.Dispose(); }
        base.Dispose(disposing);
    }
}

[EventSource(Name = "UltimateRemote-Relay")]
internal sealed class RelayEvents : EventSource
{
    internal static readonly RelayEvents Log = new();
    [Event(1, Level = EventLevel.Informational)]
    public void Status(string status) => WriteEvent(1, status);
}
