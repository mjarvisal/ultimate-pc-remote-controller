# Drawing while Sunshine or Apollo is running

## Quick setup

1. Run Ultimate Remote on the same unlocked Windows desktop as the drawing app. With Hyper-V, select the guest if the drawing app runs there. Use version 0.5.0 on both devices for the options below. Only the desktop owner receives a preview. The optional service only forwards TCP.
2. On Windows choose **Share screen** and pick the display. **Follow the Windows primary display** also follows an Apollo virtual monitor that becomes primary. Select one display by name to pause sharing when that target disappears. Be mindful that following primary can expose another screen when the virtual display closes.
3. Start with **JPEG (default)** for a baseline alongside a game stream. On Android select **Drawing and handwriting**. Try a blank canvas in a Windows app with touch drawing enabled.
4. Tap the floating pen at the upper left. Set brush style, width, color and persistence. **Clear all local ink** removes only the marks drawn on the phone. The PC app controls the actual brush and its own undo history.
5. Under **Menu → Screen preview, FPS and margins** or the pen’s **Preview settings**, inspect the capture method, delivered format, pixel dimensions, frame-rate limit, measured preview rate and input round-trip time. Measurements are approximate application-level observations. The Mbps figure excludes network and TLS overhead.

## Software video on Windows

1. Install a trusted [Windows build of FFmpeg](https://ffmpeg.org/download.html#build-windows) on a local fixed drive. The [Gyan Essentials build](https://www.gyan.dev/ffmpeg/builds/) includes libx264 for H.264 and libx265 for HEVC. You can also install the Gyan full build with `winget install --id Gyan.FFmpeg --exact`. FFmpeg is a separate download.
2. Enable **Share screen**, leave **GDI compatibility** off and choose **Preview encoder → FFmpeg (CPU)**. The host searches automatically. Check the source and full path shown under the selector. FFmpeg receives the shared images when encoding begins.
3. On Android choose **Menu → Screen preview, FPS and margins → H.264 if allowed**. Try 10 fps, 1280 pixels and 4 Mbps. Tap **Apply** and open the preview. Check the Windows status line for the active CPU codec. Try HEVC separately and compare CPU load and game frame time.

### Finding or changing the executable

- **Choose ffmpeg.exe** selects a trusted local copy manually. A valid manual selection takes priority. **Restore previous configuration** restores that choice on the next launch. If the file has moved, the host looks for an alternative and reports the detected path.
- **Auto-detect** clears the override and searches again. Use it after installing or upgrading FFmpeg. The host resolves WinGet file links and checks the standard package folders, including when a running host has an older PATH.
- **Administrator mode** displays the detected path but continues with JPEG until you confirm the file using **Choose ffmpeg.exe**. Confirm it again on each elevated launch and after clearing the override.

Detection checks local files without starting them. Finding an executable does not confirm its publisher or codec support. If the host cannot find FFmpeg, check [the Windows search order](../windows/Desktop/README.md#ffmpeg-detection) or select the executable in the installation’s `bin` folder.

### Encoding and fallback

The capture worker sends the selected crop as NV12 through a private pipe. One FFmpeg process handles successive frames at the same settings. AVI chunk sizes delimit the frames locally. Only Annex B video goes into the existing encrypted preview channel. Changing encoder, display, dimensions or rate starts a new stream of pictures with a fresh keyframe. The worker releases the child on stream end, reset or idle.

The CPU choice never requests a hardware encoder. Capture and scaling can still use the GPU. FFmpeg runs at below-normal priority and the host caps this mode at 30 fps. Encoding can still affect games through CPU, memory or network use. A missing executable, unsupported codec, stalled child or invalid output causes JPEG fallback. After correcting the issue, reopen the preview, choose another executable or click **Auto-detect**. If the phone cannot decode video it can also request JPEG. Bluetooth-only preview and GDI compatibility always use JPEG.

## Touchpad and viewport

**Show preview on touchpad** is off by default. Enable it in the Android preview settings for a live background. Touchpad gestures stay relative. A stale background disappears after 1.5 seconds without releasing a held mouse button. Screen sharing on the PC and desktop ownership are still required.

**Preview margin** sets the inset on each side as a percentage of the usable width or height. It starts at 5% and ranges from 0% to 25%. At 0% there is no added padding. The display keeps its aspect ratio, so space can remain on one axis. Controls use the spare space where possible and can overlap the picture at small margins. Increase the margin to reveal a covered target.

In **Drawing and handwriting** keep **Use two fingers to zoom and pan** on. Pinch to zoom. Move two fingers together to drag the picture while keeping the zoom level steady. The phone refreshes the source crop during the drag and on release. The ink follows the same coordinates. Disable that option to send multitouch gestures to Windows instead.

## Checking an intermittent outline

Keep the same display and Moonlight scene. Set JPEG to 10 fps and 1280 px on Android. Compare the host monitor, Moonlight client and phone, then toggle **GDI compatibility** under **Share screen** on Windows. Check for **GDI** in the phone preview status. This mode avoids the Windows Graphics Capture session and forces JPEG up to 15 fps. It can cost more CPU. The input connection should stay up. A change in the outline helps isolate a capture-path interaction. The cause of the reported red outline is unconfirmed. This build leaves Windows capture privacy indicators alone.

## Coexistence requirements

The desktop and controller must remain usable during a separate Sunshine or Apollo session. Coexistence is a release test requirement. Physical testing with these hosts is still outstanding.

| Condition | Required behavior |
| --- | --- |
| Touchpad, gyro or keyboard with touchpad preview off | No active preview requests. Stop the media socket on exit from preview modes. Release idle capture resources. |
| Stream starts or ends, display appears, disappears, rotates or changes resolution | Retire the old coordinate space, cancel active absolute contacts and refresh the preview. Keep the listener, pairing, active control connection, held keys and relative input. |
| Fixed display disappears | Suspend sharing until the matching display returns or the Windows user chooses a new target. |
| Preview congestion, codec failure or interrupted TCP media channel | Keep control traffic independent. Slow down, use JPEG or retry just the preview. |
| Game stream using the hardware encoder | Default settings must open zero video encoder sessions. Never change host display modes, GPU settings, process priority of other apps or streaming host configuration. |
| No valid preview for 1.5 seconds | Cancel pending absolute screen contacts and wait for fresh imagery. Preserve relative touchpad gestures. Preserve completed local marks in drawing mode. |
| Actual control loss | Retain the three-second watchdog, release on last control socket close and disconnect on session lock, sleep, explicit stop or revocation. A preview must never renew control. |

The default preview is deliberately modest. Input and local ink do not wait for video. JPEG, Windows Graphics Capture, image processing, memory copies, graphics drivers and network traffic can still affect an active game stream. Hardware encoding is optional and can contend for GPU resources. Keep it off for the first coexistence test. For a strict input-only setup, turn off **Share screen**.

## Capture and delivery

- Windows Graphics Capture uses a free-threaded two-frame pool. The worker takes the newest waiting image and crops it in physical pixels with D3D11. Direct2D scales on the GPU. The final image is read back into a bounded bitmap. Compatible versions of Windows also receive a capture interval hint. Older versions can generate more frames than the consumer uses.
- GDI StretchBlt supplies a lower-rate fallback for unavailable graphics capture or a long gap on a static screen. The worker checks the input desktop, monitor identity and bounds. Protected content, some exclusive fullscreen applications and HDR color fidelity remain limitations.
- The default Windows configuration sends individually compressed JPEGs. Selecting **Hardware video** allows Media Foundation to try the Android preference, H.264 or HEVC. This path converts the bitmap to NV12 on the CPU and uses a hardware transform. It can fall back to JPEG if Windows media components are absent, hardware is busy, the requested format fails or the Android decoder cannot start. On Windows N, availability depends on the installed media components and driver.
- Android uses a hardware MediaCodec decoder for video and converts the resulting YUV image for the drawing canvas. TCP has an independent mutually authenticated preview socket. Bluetooth-only preview uses small JPEGs on the existing encrypted stream and shares that link's bandwidth with input.
- The phone requests one frame at a time. Zoom preserves the requested source region, favoring detail over rate. The encoder associates a delayed output with the viewport used for that frame. Compression and color conversion can reduce fidelity even at 1:1 scale.

| Android preview setting | Default | Available |
| --- | --- | --- |
| Show preview on touchpad | Off | Off, on |
| Preview margin | 5% per side | 0–25% in 1% steps |
| Format | H.264 when Windows allows it, otherwise JPEG | JPEG, H.264, HEVC |
| Frame rate limit | 10 fps | 5–120 fps. CPU video up to 30 fps. JPEG up to 15 fps. Bluetooth up to 3 fps. |
| Bandwidth target | 4 Mbps | 0.5–40 Mbps on TCP. Bursts can exceed the target. |
| Resolution limit (long edge) | 1280 px | 512–2048 px. Bluetooth up to 512 px. |
| Adapt to slower connections | On | Reduce non-zoomed resolution and slow requests under load. |

These are limits and targets. Single-frame request time, codec buffering, transport and decoding determine the delivered rate. The implementation prioritizes low interference over chasing the maximum rate.

## Local ink

The phone draws each sampled stroke in the normalized coordinates it sends to Windows. Stylus input takes priority over incidental finger contacts. The local overlay tracks the viewport during pan and zoom. It cannot follow document scrolling on the Windows side. The PC receives absolute Windows touch contacts, including pressure where available. Windows Ink pen events, tilt and eraser tools remain outside this build.

| Control | Effect |
| --- | --- |
| Pen, Marker or Dashed | Choose a solid, translucent or dashed local stroke. Select one of eight colors and 1–24 dp width. |
| Fade | Defaults to 0.6 seconds after lift followed by a 1.2-second fade. Adjust delay from 0–10 seconds and fade time from 0.2–5 seconds. |
| Keep | Completed strokes stay in memory across preview and display resets until cleared, leaving Drawing or disconnecting. Old strokes in long sessions are flattened to limit memory use. |
| Off | Disable feedback for new strokes. |
| Reset zoom | Return to the full display. |
| Clear all local ink | Erase the local overlay. No keystroke or erase action is sent to Windows. |

## Physical coexistence acceptance test

1. Play an ordinary scene through Moonlight for five minutes with the controller disconnected. Record stream resolution, frame rate, latency, dropped frames, encoder usage and host CPU load. Repeat with the controller connected in ordinary touchpad mode, then during drawing at the defaults. Compare the same scene under similar network conditions.
2. Start and stop an Apollo virtual display while a modifier is held in an empty editor. Verify the input session stays connected and the original key-up arrives. Change resolution, rotate, move the display to negative coordinates and return to normal. Verify the corners and center after each change. A held screen stroke must terminate, with no line crossing onto the new screen.
3. Pin a monitor, disconnect it and verify another screen does not appear. Reattach it. Test **Follow the Windows primary display** separately. Verify a fresh overview appears and single-finger drawing resumes.
4. At 5 fps draw fast loops. Check the local trail between frames, Keep, zoom, fade and clear. Check that clearing leaves the Windows canvas untouched. Disable sharing while drawing and verify relative input and typing still work.
5. Test H.264 and HEVC separately with **FFmpeg (CPU)**, then with **Hardware video**. Inspect actual format in **Preview settings**. Check fallback on an unavailable encoder. Test Bluetooth-only and dual-path failover separately. Repeat with the service relay if used.
