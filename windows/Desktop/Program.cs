using System;
using System.Security.Principal;
using System.Threading;
using System.Windows.Forms;

namespace UltimateRemote;

internal static class Program
{
    [STAThread]
    private static void Main()
    {
        ApplicationConfiguration.Initialize();
        try
        {
            using var principal = WindowsIdentity.GetCurrent();
            if (!Environment.UserInteractive || new WindowsPrincipal(principal).IsInRole(WindowsBuiltInRole.Administrator))
            {
                MessageBox.Show("Start the controller as a regular user on your Windows desktop. Elevated sessions are disabled.",
                    "Ultimate PC Remote", MessageBoxButtons.OK, MessageBoxIcon.Warning);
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
            input.UsingPadFallback += window.NotifyPadFallback;
            Application.Run(window);
        }
        catch (Exception ex)
        {
            MessageBox.Show(ex.Message, "Ultimate PC Remote", MessageBoxButtons.OK, MessageBoxIcon.Error);
        }
    }
}
