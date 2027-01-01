# Optional Windows TCP relay

Use the [desktop agent](../Desktop/README.md) directly for a simple installation. The optional service lets the Windows Service Control Manager own the network listener. It accepts TCP on one configured LAN or VPN interface and relays the encrypted byte stream to a signed-in desktop agent at 127.0.0.1. Bluetooth always connects to the desktop agent directly.

Only the desktop agent handles TLS identities, QR invitations, PINs, input, display capture, UI Automation and approvals. The relay cannot unlock Windows or control a PC without the agent. It has no stored keys, firewall configuration or interactive desktop access.

## Build and test

Run from the source root with .NET 10 SDK.

```powershell
dotnet run --project windows/Service.Tests
dotnet publish windows/Service/UltimateRemoteRelay.csproj -c Release -r win-x64 --self-contained true
```

The automated tests use ephemeral local sockets. They cover configuration validation, wrong and missing readiness responses, forwarding in both directions, the connection limit and cancellation. They do not install a service or exercise Windows service registration.

## Manual installation on Windows 11 x64

1. Copy the complete published relay directory to `C:\Program Files\UltimateRemote\Relay` under administrator control. Standard users should have read and execute permissions only. Keep the desktop agent separate.
2. Select a stable IP assigned to a currently active local adapter. The example uses `192.168.50.20`. Replace it with the PC's own private IPv4, shared VPN IPv4 (100.64.0.0/10) or unique-local IPv6 address. The relay rejects public addresses, wildcards, loopback and hostnames.
3. In an elevated **Command Prompt** (`cmd.exe`), use the following command as a single line. The backslash-escaped quotes preserve the executable path in the service configuration. Leave a space after each option's equals sign.

```bat
sc.exe create UltimateRemoteRelay type= own start= demand obj= "NT AUTHORITY\LocalService" binPath= "\"C:\Program Files\UltimateRemote\Relay\UltimateRemoteRelay.exe\" --listen 192.168.50.20 --port 47381 --desktop-port 47382" DisplayName= "Ultimate PC Remote Relay"
```

4. Verify the service configuration with the command below. Check that the executable path is quoted, the service is demand-start, the account is `NT AUTHORITY\LocalService` and the desired IP and both ports are present. The relay rejects any other account and does not accept additional startup arguments.

```bat
sc.exe qc UltimateRemoteRelay
```

5. In the regular user's desktop app, check **Use service relay**, set TCP to the desktop port (47382 by default), choose permissions and select **Start listening**. The address becomes 127.0.0.1 automatically.
6. Start the service and check for the RUNNING state in the elevated Command Prompt.

```bat
sc.exe start UltimateRemoteRelay
sc.exe query UltimateRemoteRelay
```

7. Choose **Pair with QR** and select the service's configured external address and port (47381 by default). Choose **Scan PC QR code** on Android, compare the phone codes and approve on the PC only if they match. For manual connections use **Pair with PIN** and compare the PC fingerprint. If Windows Firewall blocks access, restrict any exception to the relay program, intended adapter and trusted peers. Keep the desktop port local. No firewall rules are installed automatically.

Use distinct TCP ports from 1024 through 65535. Stop the service before changing interface or port settings. The service starts manually after a reboot.

## Scope and limits

- Up to eight socket pairs are active. A TCP controller with drawing preview uses two pairs, one for input and one for screen frames. Both use the same ports. Each direction has a 16 KiB transfer buffer. When either end closes, both directions stop.
- The relay waits up to 1.5 seconds for the loopback connection and its eight-byte `UR-LINK1` readiness marker. It sends this marker to neither Android nor other networks. A missing, stalled or incompatible listener causes immediate disconnection or timeout. This fixed marker detects configuration mistakes. Authentication still relies on end-to-end TLS and the PC key verified during pairing. Use machines with trusted local accounts.
- The first transfer must begin within ten seconds. Subsequent inactivity expires after 100 seconds to allow the 90-second pairing prompt. The desktop's authenticated input watchdog retains its three-second limit.
- Status diagnostics use ETW provider `UltimateRemote-Relay`. No payloads, endpoints, PINs, keys or client labels are logged by the relay. The service can remain in the RUNNING state while the desktop agent is closed. In this case every incoming connection is closed.

## Stop and remove

In an elevated Command Prompt, stop the relay and confirm the STOPPED state before deleting its registration. This leaves the desktop agent and its paired devices intact.

```bat
sc.exe stop UltimateRemoteRelay
sc.exe query UltimateRemoteRelay
sc.exe delete UltimateRemoteRelay
```

Microsoft references include [service creation](https://learn.microsoft.com/windows-server/administration/windows-commands/sc-create), the [LocalService account](https://learn.microsoft.com/windows/win32/services/localservice-account), [status queries](https://learn.microsoft.com/windows-server/administration/windows-commands/sc-query) and [removal](https://learn.microsoft.com/windows-server/administration/windows-commands/sc-delete).
