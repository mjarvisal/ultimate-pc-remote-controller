# UR/1 transport and input protocol

## Endpoints and trust

The same application protocol runs over a TCP socket (Wi-Fi, Ethernet or routed VPN) or an authenticated Bluetooth Classic RFCOMM socket. The service UUID is `2f1e15f4-4d7b-4e31-af61-cf3ac6f3eb26`. Android connects to a bonded device. Windows advertises an RFCOMM service when requested. Each path is independently protected by mutually authenticated TLS 1.3. The Android SSLEngine and Windows SslStream own the TLS record layer. The optional LocalService runner forwards TCP ciphertext to the desktop on loopback. Its local readiness marker is consumed by the relay before it forwards any application traffic.

Windows uses a named, non-exportable ECDSA P-256 CNG key for the current user. The self-signed server certificate is reissued on startup with that key. The Android client uses a P-256 Android Keystore key. A pin is the SHA-256 digest of the DER SubjectPublicKeyInfo. Windows stores full client pins, labels, desktop priorities and approval times in `%LOCALAPPDATA%\UltimateRemote\peers.db` using the Windows SQLite engine. Android stores full host pins keyed by endpoint in private preferences. The displayed PC fingerprint contains the first 96 bits. A different PC key at an existing address requires deliberate removal of the pin and enrollment again.

## PIN enrollment and reconnection

1. The PC owner opens a 90-second pairing window. Existing Xbox controllers remain active. Shared desktop input and preview pause during pairing. Only one approval dialog is active.
2. TLS authenticates possession of the self-signed keys. The host checks a known client pin or admits a provisional candidate during pairing. For a known endpoint the phone verifies the stored PC pin during TLS. A new endpoint stays provisional until the user compares fingerprints. Session resumption is disabled on the server.
3. The host writes one byte inside TLS. A value of 1 requests a pinned reconnect. A value of 2 requests explicit enrollment. An unknown endpoint cannot use 1. The user must verify all displayed groups before the phone sends an enrollment hello.
4. Android generates an eight-digit random PIN. It sends the digits and device label inside TLS. Windows asks the local user to confirm the PC fingerprint and enter the same digits. A wrong PIN, cancellation or expiry ends this approval. The PIN is transient and never serves as an encryption key.
5. The host sends a ready frame once it admits the device. Only then does Android persist the verified PC pin and enable commands. The second transport must authenticate to the same full PC pin, present the same client key and join the same random session. A second path joins the existing phone without acquiring another controller.

Checking the fingerprint is essential to first-contact identity. The PIN alone cannot protect a user who authorizes an impostor. Revoke lost phones. Protect the desktop profile and phone unlock credentials. A privileged or compromised endpoint is outside this trust model.

## Simultaneous clients

The host admits up to four phones by full paired public key fingerprint. Each phone has one active random session ID, a set of control paths, a sequence window, a watchdog and its own Xbox report state. Session IDs cannot collide across active clients. A fifth client cannot displace an existing player. On loss of the last control path, revocation or expiry, the host releases that phone's controller. Media sockets never keep a player connected.

Windows stores a desktop priority of 0 through 100 per paired identity. Existing devices migrate to 0. The highest connected priority wins, with earliest admission breaking ties. Local edits take effect immediately. The host releases outstanding desktop keys, buttons and contacts on handover. Only the owner can inject shared desktop input, including touch, drawing and the legacy fallback, or receive focus hints and preview images. Previous-owner callbacks are invalidated. Shared control pauses during pairing and local approval. A controller reset from another phone cannot release the owner's keys. Every trusted phone can eventually inherit desktop control.

Xbox output keeps one target per phone and accepts independent kind 11 reports even while another phone owns the desktop. Android mixes gamepad motion locally into kind 11, and sends gyro mouse through kind 2, subject to desktop ownership. There are no motion-specific wire messages. Wi-Fi and Bluetooth carry identical reports.

## QR enrollment

A QR code is an alternative to manual PIN enrollment on a TCP connection. The desktop opens one pairing window for up to 90 seconds. Direct mode advertises the address and port of the listener. For the optional relay the PC owner selects the external interface and port. The scanner accepts numeric IP addresses and does not launch URLs. The invitation is private and should be scanned from the trusted desktop.

The text begins with `urpc:1:` followed by unpadded Base64URL of the following big-endian fields.

| Bytes | Field |
| --- | --- |
| 1 | Address length, 4 or 16 |
| 4 or 16 | IPv4 or IPv6 address in network order |
| 2 | TCP port, 1024 through 65535 |
| 8 | Expiration, Unix time in seconds |
| 32 | SHA-256 digest of the PC certificate's DER SubjectPublicKeyInfo |
| 32 | Single-use random ticket |

1. Android checks the format, endpoint, timestamp and any previously saved key for the endpoint. Its clock must place expiration in the next 120 seconds. Windows enforces its own 90-second limit using a monotonic clock.
2. The client pins the complete PC key from the invitation during mutual TLS. Status byte 3 permits a QR claim. A PIN or ordinary reconnect hello cannot substitute for a QR claim.
3. Windows validates the ticket against a stored digest and consumes it under the session lock. Both apps show the first 12 hexadecimal characters of the phone's public-key digest in three groups. The PC user compares the phone code before selecting **Approve**. Reject unexpected requests and mismatches.
4. Approval sends response 134. The same TLS session must return a valid empty confirmation within five seconds and before the original expiry. Windows saves the client pin only then. Android saves the endpoint and server pin only on receipt of ready. Rejection, cancellation, timeout or a missing confirmation requires a new invitation.

Bluetooth-only pairing uses the PIN flow. Once enrolled, TCP and Bluetooth share the same device keys and normal command format.

## Wire format

Every value is big-endian. Each packet after the single status byte has the following layout.

| Offset | Bytes | Meaning |
| --- | --- | --- |
| 0 | 4 | Length from magic through CRC, excluding this word |
| 4 | 2 | Magic 0x5552 |
| 6 | 1 | Protocol version 1 |
| 7 | 1 | Message kind |
| 8 | 16 | Random nonzero session identifier, byte order preserved on both platforms |
| 24 | 8 | Signed 64-bit sequence number |
| 32 | 8 | Monotonic sender time in milliseconds |
| 40 | variable | Payload |
| last 4 | 4 | CRC-32/ISO-HDLC over magic through payload |

The minimum length is 40. Command payloads are limited to 8192 bytes. Responses are limited to 1 MiB plus 16 bytes of crop metadata. Each transport is a byte stream, so a short read is assembled before parsing. The CRC provides an independent accidental-corruption check. TLS provides authenticated encryption.

| Android kind | Payload |
| --- | --- |
| 0 | Hello, sequence 0. Empty on reconnect or eight ASCII PIN digits followed by a UTF-8 device label on enrollment. |
| 1 | Heartbeat, no body. Sent every 300 ms. |
| 2, 4 | Two signed 32-bit integers. Relative mouse delta or horizontal and vertical wheel motion, 120 units per detent. |
| 3 | One byte for left, right or middle (1, 2, 3), then one byte for up or down (0, 1). |
| 5 | Strict UTF-8 text including incremental composing suffixes. Windows injects ordered UTF-16 code units, including surrogate pairs. |
| 6 | 16-bit virtual key followed by 0 or 1. Extended numpad Enter uses 0x010D. |
| 7 | Release controller-owned inputs and reset the gamepad. |
| 8, 10 | Screen touch or precision pad contact. Byte ID and phase (0 down, 1 move, 2 up, 3 cancel), then normalized 32-bit floats for X, Y and pressure. Modern screen touch adds the four-byte display revision. Precision contacts have no revision. |
| 9 | Legacy JPEG request. Four normalized floats for X, Y, width and height, then two 32-bit positive pixel limits. |
| 11 | A 32-bit Windows GamepadButtons mask restricted to 14 bits, then six floats for the two sticks and triggers. |
| 12 | QR claim, sequence 0. Single-use 32-byte ticket and a UTF-8 device label of 1–96 bytes. |
| 13 | QR confirmation, sequence 0. Empty body, same session as the claim. |
| 14 | Join a separate TCP media channel. Empty body and sequence 0. |
| 15 | Preview pull. 32-byte body described below. |

Each server path numbers responses independently, starting at 1. Response 128 means ready, 129 echoes the eight-byte heartbeat timestamp, 130 carries the focus hint bit, 131 carries four crop floats and JPEG bytes, 132 indicates unavailable sharing and 133 requests preview backoff. For QR enrollment only, response 134 (empty body, sequence 1) conveys local approval. Ready follows the phone confirmation at sequence 2. Android starts ordinary input at sequence 1 for every enrollment method.

Version 0.5.0 retains the UR/1 packet types used by dev.13. Live typing sends new UTF-8 suffixes with kind 5. Revisions erase the changed suffix via kind 6 Backspace pairs. IME Return and Tab use kind 6. The controller limits the reversible draft to 64 code points. Kind 130 sends a boolean on an eligibility change or renewed remote click in an eligible field. It carries no document content. Both virtual and physical gamepads use kind 11. The overlay emits a neutral report on release, mode change or keyboard presentation.

Android can mix phone motion into the latest physical Bluetooth or USB controller state before encoding kind 11. Each update uses the original axes and button mask. There is no additional raw controller packet or second controller slot. An optional mouse mapping uses the existing kind 2 path. A sensor stall removes the motion contribution while controller removal clears the full state.

## Drawing preview channel

The 0.5.0 controller and desktop keep the dev.3 media wire format. The media path uses the same listener, wire format, TLS 1.3, full key pins and random session ID as input. Status 1 and a kind 14 hello require an existing live TCP controller with the same identity and session. A new media socket replaces the previous one. Ready (128) is response 1. Each direction has independent, contiguous sequence numbers. Media never extends the control lease. A bad media sequence closes only that socket. With only Bluetooth, kind 15 can also travel on the control path and requests small JPEGs.

Each kind 15 body starts with the same 24 bytes as kind 9. Byte 24 selects JPEG (0), AVC (1) or HEVC (2). Byte 25 is the requested rate limit in fps from 5 through 120. Bytes 26–27 must be zero. A 32-bit positive kbps target from 500 through 40000 follows. The default Windows setting enforces JPEG regardless of the phone's codec preference. The desktop alone selects hardware or FFmpeg software encoding. Both produce the same video packet format. The software path caps the accepted rate at 30 fps. Touchpad preview requests the full display without changing mouse input semantics. Margin and drawing gesture settings remain local.

FFmpeg discovery and manual selection run entirely on the Windows desktop. The protocol carries no executable path or command line. The selected codec and frame rate in response 135 describe the actual output, including any fallback to JPEG. A preview reset does not renew or terminate the input lease.

Response 135 carries a 32-byte header and a JPEG or one video access unit. The payload including header is limited to 1 MiB. AVC and HEVC use Annex B with codec parameter sets at random access points.

| Offset | Width | Field |
| --- | --- | --- |
| 0 | 16 | Four normalized crop floats for the encoded picture |
| 16 | 4 | Display revision |
| 20 | 4 | Two 16-bit pixel dimensions |
| 24 | 1 | Actual codec |
| 25 | 1 | Random access flag |
| 26 | 1 | Windows Graphics Capture (1) or GDI (0) |
| 27 | 1 | Applied fps limit |
| 28 | 4 | Encoder instance serial, zero for JPEG |

Each display revision invalidates screen contacts before new images are accepted. Kind 136 carries the four-byte new revision on control paths as a best-effort hint. Each picture repeats its own revision. The phone retires older images and requests a fresh overview. The PC discards mismatched touches. A previously captured frame completing after the display changes cannot authorize new coordinates. Kind 132 pauses the preview and allows a later retry. Kind 133 signals backoff or a pending frame.

## Fault handling

The design applies selected black-channel principles from [IEC 61784-3](https://webstore.iec.ch/en/publication/24816) to untrusted transports. There is no safety profile, residual-error calculation, independent safety layer or SIL claim.

| Fault | Endpoint behavior |
| --- | --- |
| Duplicated input | The phone serializes once and enqueues the same frame on each active path. Windows applies a new sequence once. Duplicates cannot renew the watchdog. |
| Path delay or loss | Both paths are ordered streams. The first valid next sequence wins. A gap or time regression closes the offending path. The other can continue from the last accepted sequence. |
| Delayed backlog | The receiver estimates the smallest observed difference between local and sender monotonic clocks. A new frame more than 750 ms behind that baseline is rejected. This detects increased delay, with no absolute one-way time guarantee. |
| Incorrect recipient or session | TLS key pins bind both endpoints. Each application packet must carry the admitted session ID. |
| Invalid length, encoding, CRC or command | Parsing is bounded. An invalid stream is dropped. A failed input action resets the session. |
| Silence | A lease starts on admission. New accepted input or a heartbeat renews it. The receive path refuses fresh input at 3000 ms of silence. A 25 ms periodic check enforces release, subject to thread scheduling. Closing the last socket resets immediately. |
| Overload | A 192-frame phone queue per path, bounded response queues, per-session rate limits and up to 16 accepted host transports (eight in the optional relay) limit backlog. Saturated paths disconnect. |
| Lost display | The phone cancels touchscreen contacts and blocks new drawing if no frame arrives for 1.5 s. |
| Local reset or session loss | Release tracked buttons, keys, touch contacts and pad state. Windows desktop restrictions can prevent injection during a desktop switch. Test recovery on actual hardware. |

A heartbeat echo updates measured RTT on each path. The relative mouse coalesces motion at approximately 5 ms intervals. On connections with RTT of at least 24 ms, sustained motion can receive up to 12 ms of lead, limited to 12 counts per axis. The client reconciles that lead on later samples, after rest or before a click. Windows pointer acceleration may change final screen displacement. Disable compensation for precise mouse work. Absolute coordinates and keys are never predicted.

TCP connects first in dual mode. Once Bluetooth has joined, either may continue alone. Reconnect from the menu to restore both routes after a failure. Automatic path rejoining and mid-session retransmission of missing commands are outside this build.

## Platform references

- [Android Bluetooth socket connection](https://developer.android.com/develop/connectivity/bluetooth/connect-bluetooth-devices) and [Windows RFCOMM](https://learn.microsoft.com/windows/uwp/devices-sensors/send-or-receive-files-with-rfcomm)
- [Android Keystore TLS digest authorization](https://developer.android.com/reference/android/security/keystore/KeyGenParameterSpec.Builder#setDigests(java.lang.String...)) and [TLS availability on Android 10](https://developer.android.com/about/versions/10/behavior-changes-all)
- [Android input methods](https://developer.android.com/develop/ui/views/touch-and-input/creating-input-method) and [keyboard visibility and focus](https://developer.android.com/develop/ui/views/touch-and-input/keyboard-input/visibility)
