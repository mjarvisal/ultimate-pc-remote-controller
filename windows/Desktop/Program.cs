using System;
using System.Security.Principal;
using System.Threading;
using System.Windows.Forms;

namespace UltimateRemote;

internal static class Program
{
    [STAThread]
    private static void Main(string[] args)
    {
        if (args.Length==2 && args[0]=="--watch" && int.TryParse(args[1],out int pid))
        {
            try
            {
                using var process=System.Diagnostics.Process.GetProcessById(pid);
                if(process.MainModule?.FileName!=Environment.ProcessPath)return;
                process.WaitForExit();
                if(process.ExitCode==0 || !Startup.Load().Recover)return;
                Thread.Sleep(5000);
                if(Startup.Load().Recover)System.Diagnostics.Process.Start(Environment.ProcessPath!, "--recover");
            }
            catch(Exception) { }
            return;
        }
        bool started=false;
        ApplicationConfiguration.Initialize();
        Application.SetUnhandledExceptionMode(UnhandledExceptionMode.ThrowException);
        try
        {
            using var principal = WindowsIdentity.GetCurrent();
            if(!Environment.UserInteractive)return;
            bool elevated=new WindowsPrincipal(principal).IsInRole(WindowsBuiltInRole.Administrator);
            var config=Startup.Load();
            if(config.Admin && !elevated && !args.Contains("--approved"))
            {
                try
                {
                    System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo(Environment.ProcessPath!,
                        args.Contains("--recover")?"--approved --recover":"--approved"){UseShellExecute=true,Verb="runas"});
                    return;
                }
                catch(System.ComponentModel.Win32Exception){config=config with { Admin=false };}
            }
            if(elevated && (!config.Admin || !args.Contains("--approved"))){
                MessageBox.Show("Launch normally and select administrator mode in Startup settings.");
                return;
            }

            using var instance = new Mutex(true, @"Local\UltimateRemote.Desktop." + principal.User?.Value, out var first);
            if (!first)
            {
                MessageBox.Show("The desktop controller is already running in this session.", "Ultimate PC Remote");
                return;
            }

            using var input = new DesktopInput();
            using var host = new Host(input);
            using var window = new MainWindow(host);
            window.SetupStartup(config,elevated,args.Contains("--recover"));
            input.UsingPadFallback += window.NotifyPadFallback;
            window.Shown+=(_,_)=>started=true;
            Application.Run(window);
        }
        catch (Exception ex)
        {
            Environment.ExitCode=1;
            if(!started || args.Contains("--recover") || !Startup.Load().Recover)MessageBox.Show(ex.Message, "Ultimate PC Remote", MessageBoxButtons.OK, MessageBoxIcon.Error);
        }
    }
}
