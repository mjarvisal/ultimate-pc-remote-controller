# PC Keyboard

The controller bundles the **PC Keyboard · Remote** IME. Install the separate **PC Keyboard** APK only if you want an independent installation. Both variants use this module. The standalone app requests no network permission. The IME uses Android’s active input connection, stores only keyboard mode, layout choices and the vibration preference, and contains no networking code. When the controller is the focused editor, its own connection sends the input to the PC.

Open keyboard setup, enable the IME in Android settings, and choose it in the system picker. The test field lets you check typing locally. The controller also accepts other Android keyboards.

## Vibrate on keypress

This switch is on by default for new and existing users. In Ultimate PC Remote open **Menu → Set up the included PC keyboard** before connecting. For the standalone installation, open **PC Keyboard**. Each installation remembers its own choice. Try it in the test field on the same screen.

The keyboard requests Android’s keyboard press effect once for each finger that touches a key. Letters, modifiers, navigation, toolbar controls, numpad, Raw mode and composition candidates all use the same setting. Holding an arrow or Backspace repeats the key without repeating the vibration. Releasing a key, dragging, touching a gap or sending text programmatically produces no keypress vibration. The effect follows the phone's system haptic settings. Other input methods and the gamepad have separate behavior.

![PC Keyboard setup showing the default vibration switch](../../docs/screens/keyboard-vibration.png)

## Navigation buttons on Samsung One UI

With gesture navigation, you can leave **Show input method button on navigation bar** and **Show button to hide keyboard** on. The keyboard checks the space reserved by Android for visible bars and gestures. It adds any missing space to the keyboard panel. Home, End and the arrows keep their normal sizes. The keyboard checks the available space again when you reopen it, rotate or change display size. No permissions or manufacturer-specific settings are needed.

For **PC Keyboard · Remote**, update the controller. Update **PC Keyboard** separately only if you use the standalone installation. The two apps have separate settings.

## Set the alternate layout

In the standalone app open **PC Keyboard → Alternate layout → Change**. In Ultimate PC Remote open **Menu → Set up the included PC keyboard → Alternate layout → Change** before connecting. Search by native name, English name, region, tag or badge. For example, search for *Shqip* or *SQ* to pair US English with Albanian. The setting affects only the keyboard package you configured.

[All 139 alternate layouts](../../docs/KEYBOARDS.md) are bundled offline. Regional and language variants can share a physical layout. The default alternative is Finnish. The active side on a new install is Finnish on Finnish-language devices and US elsewhere. An update from dev.4 preserves the selected side. Changing the alternative in settings keeps the current side active. Selecting from the quick picker also switches to the new layout immediately.

| Control | Behavior |
| --- | --- |
| Compact, Split, PC | Switch layouts. Split leaves a gap for thumb typing. PC exposes function keys, separate left and right modifiers, and the editing cluster. |
| 123 | Open additional symbols. Use Shift for shifted punctuation. In the remote’s full PC layout, these keys are already present and Raw replaces 123. |
| Pad | Show the numeric keypad. In PC mode at 720 dp or wider it appears alongside the main keys. On smaller screens the keypad is a separate layer. Home, End and the arrows remain visible on every layer. |
| Language key | Shows the current layout code. Tap to switch between US and your alternative. Hold to open the alphabetical quick picker inside the keyboard. Use Cancel to return unchanged. |
| Shift, AltGr | Key labels change on touch. Tap for one character or hold while typing several. Tap an armed modifier again to cancel it. In text mode a tap carries across ABC, 123 and Pad switches. |
| Ctrl, Alt, Win | Combine modifiers before the final key for a shortcut. Holding a modifier alone sends a standalone press on release. |
| Raw | In the controller’s PC layout, use immediate key-down and key-up events for simultaneous holds such as W + Shift. Changing modes or hiding the IME releases held keys. |
| IME, Hide | Show the system keyboard picker or dismiss the keyboard. |

### Numbers and punctuation

Compact, Split and PC place the number row above the letters. Split groups 1 through 5 under the left thumb and 6 through 0 under the right. Use **123** for more symbols. The separate **Pad** page keeps its calculator arrangement. Shift, Ctrl, Win, Alt and, where supported, AltGr are available on the letter, symbol and keypad pages.

The number row follows the selected language. In text mode, a smaller digit marks a long-press alternative. For example, on French AZERTY, tap the second key for `é`, press Shift then the key for `2`, or hold the key for `2`. On Japanese kana, tap for kana or hold for a digit. In Raw mode use physical number keys with the Windows layout or the numeric keypad.

Each page checks its visible characters with and without Shift, AltGr and Shift+AltGr. When a character is missing, the keyboard adds `!` before Space or `?` after Space. These extra buttons send Unicode even in Raw mode. They leave held physical keys alone.

| Character | Compact and Split, Finnish or US | Full PC, Finnish | Full PC, US |
| --- | --- | --- | --- |
| `!` | Shift + 1 | Shift + 1 | Shift + 1 |
| `?` | Tap `?` beside Space | Shift with the `+` key | Shift with the `/` key |

![Finnish Split keyboard with number row and direct question mark](../../docs/screens/keyboard-fi-split.png)

![French Compact keyboard with long-press digit hints and direct exclamation mark](../../docs/screens/keyboard-fr-compact.png)

### What the keys show

Shift, Caps Lock, AltGr and Shift+AltGr use the selected layout in all three modes. For example, German swaps Y and Z, French uses AZERTY and Polish (Programmers) maps AltGr+A to ą and Shift+AltGr+A to Ą. Assigned AltGr characters are highlighted in mint. Dimmed positions remain available for physical shortcuts. An ordinary right Alt is shown for layouts without an AltGr layer. A dotted circle makes a combining mark visible on the key and never becomes part of the text.

| Press | Finnish | US |
| --- | --- | --- |
| Shift + 2 | " | @ |
| Shift + 4 | ¤ | $ |
| Shift + 7 | / | & |
| AltGr + E or 5 | € | Right Alt shortcut |
| AltGr + M | µ | Right Alt shortcut |
| AltGr + 2, 3 or 4 | @ £ $ | Right Alt shortcut |
| AltGr + 7, 8, 9 or 0 | { [ ] } | Right Alt shortcut |

### Text and composition

- **Finnish** includes the ISO key next to left Shift for `<`, `>` and `|`. The standard Finnish and Swedish profiles send literal accents. Layouts with accent composition, such as German, highlight available accented letters after a dead key. Tap the accent and then Space to type the accent by itself.
- **Mandarin** supports Simplified and Traditional Chinese. Type one Pinyin syllable without a tone and use v for ü. Tap a character, page through choices with the arrows or press Space for the first choice. Tap the spelling to send it literally. There is no phrase prediction.
- **Korean** composes two-set Hangul syllables. **Japanese** types hiragana, AltGr gives katakana and Shift provides small kana where available. Add ゛ or ゜ after a kana. The top row types kana in all three layouts. Tap the preview to commit. Use the Android IME picker for kanji conversion.
- Backspace edits a pending character. Switching layouts or pressing Hide commits the preview, including any unconverted spelling. Changing editor discards any uncommitted preview so it cannot appear in the next field.

### Remote behavior

Text mode sends Unicode directly, regardless of the Windows layout. Raw sends individual physical events. Match the Windows input layout, input method and lock state manually for Raw. Local composition is disabled in Raw. Exact behavior depends on the active Windows keyboard driver. The controller does not change Windows settings.

Standalone dev.10 can send ordinary text through the dev.3 or dev.4 controller. In Raw mode use at least controller dev.4 for ISO and dev.5 for Brazilian ABNT_C1 and OEM_8. The dev.10 APKs use the same test certificate as both dev.9 apps. No Windows protocol changes are needed.

The editor flag `eu.pulzargames.keyboard.remote` selects physical numpad and Enter events plus the Raw option. It only changes input formatting. Text input commits Unicode directly. Other Android editors control how they handle special keys and shortcuts. Windows keyboard lock indicators are not synchronized back to the IME.

## Data and maintenance

The source includes the generated Java data and licenses. Builds need no network access for keyboard data. The layout generator uses the [Unicode CLDR 43 keyboard archive](https://unicode.org/Public/cldr/43/keyboards.zip) with Windows key maps, paired transforms, and locale aliases in `tools/layouts/layouts.tsv`. The [scan code tables](https://kbdlayout.info/) identify physical key overrides in `tools/layouts/physical.txt`. Mandarin lookup uses [Unicode 17 Unihan](https://www.unicode.org/Public/17.0.0/ucd/Unihan.zip). Each generator verifies the archive checksum.

```bash
python3 tools/layouts/generate.py /path/to/keyboards.zip
python3 tools/pinyin/generate.py /path/to/Unihan.zip
```

## Verification

Run `sh android/keyboard/checks/run.sh` from the project root with JDK 17 or newer. When `ANDROID_HOME` includes platform 36, the script checks every key name against the Android SDK in addition to the pure Java layout and key dispatch tests.

See the [Android keyboard view test instructions](../../docs/VERIFY.md#keyboard-view-tests) for automated picker, switching and text entry tests with both APKs.

For the local SDK build on Linux with JDK 17+, Android platform 36, build-tools 36.0.0, Bash and Python 3, run `tools/build-android-local.sh standalone`. The output is `android/standalone/build/outputs/apk/debug/standalone-debug.apk`. The script makes a private local test key in `~/.android` and verifies the APK signature and alignment. Keep that key and its companion password file outside the source tree. Use the same key for local test updates. The script supports the two current Java-only applications with one shared library.

On a device, select German in settings, switch US → DE, test AltGr+Q and check that the choice survives reopening. During an active connection hold DE, choose Albanian and check Ç and Ë. Confirm that switching back to US preserves the connection. In Chinese try ni and select 你. Then try the remote in a text editor. Check `Ää Öö Åå`, Ctrl+Shift+Left, Home, End and numpad Enter. Hold the language key and choose FI, hold AltGr and tap E then M. Check that € and µ appear on the keys and in the editor. Release AltGr, tap Shift, open 123 and check that 2 shows a double quote. Repeat with US and check for @. Rotate with Pad visible. Hold several keys in Raw, then dismiss the keyboard and verify all keys are released. Repeat with the standalone variant and with a different default IME.
