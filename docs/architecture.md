# GhostHID Architecture Specification

GhostHID turns an Android smartphone into a hardware Bluetooth Human Interface Device (HID) peripheral. It allows a host workstation or automation agent to inject keystrokes, pointer gestures, and credential sequences into a target computer.

## System Topology

The system comprises three physical or logical tiers:
1. **Host Workstation:** Runs the Go CLI (`ghid`), automation scripts, or AI agent workloads.
2. **Android Gateway Phone:** Runs the `com.sj010.ghid` app (Material 3 Compose UI + `HidService` foreground service) and handles Bluetooth HID profile communications.
3. **Target Computer:** Any computer running Windows, macOS, or Linux paired with the phone over Bluetooth Classic.

```mermaid
flowchart TB
    subgraph Host["Host Workstation (macOS / Linux)"]
        CLI["ghid CLI (Go Binary + read-only cache)"]
    end

    subgraph Phone["Android Gateway (API 28+)"]
        ADBServer["adbd (ADB Daemon)"]
        Receiver["HidCommandReceiver (BroadcastReceiver)"]
        Service["HidService (Foreground Service)"]
        BTDaemon["bluetoothd (Android Bluetooth Daemon)"]
        StatusFile[("status.json (Flash Storage)")]

        ADBServer -->|Explicit Intent| Receiver
        Receiver --> Service
        Service -->|BluetoothHidDevice API| BTDaemon
        Service -->|State Persistence| StatusFile
        ADBServer -.->|Cat File| StatusFile
    end

    subgraph Target["Target Host (Windows / macOS / Linux)"]
        BTHost["Bluetooth Controller (HCI)"]
        OSInput["OS HID Driver Stack (kbdclass.sys / mouclass.sys)"]
        BTHost --> OSInput
    end

    CLI -->|ADB USB or Wi-Fi TCP:5555| ADBServer
    BTDaemon -->|Bluetooth Classic HID L2CAP PSM 0x11 / 0x13| BTHost

    classDef host fill:#E6F3FF,stroke:#0066CC,stroke-width:2px,color:#003366
    classDef phone fill:#E8F8F5,stroke:#1ABC9C,stroke-width:2px,color:#0E6251
    classDef target fill:#FEF9E7,stroke:#F39C12,stroke-width:2px,color:#7D6608
    classDef storage fill:#EAECEE,stroke:#5D6D7E,stroke-width:2px,color:#1B2631

    class CLI host
    class ADBServer,Receiver,Service,BTDaemon phone
    class StatusFile storage
    class BTHost,OSInput target
```

## Android Gateway Subsystem

The Android package `com.sj010.ghid` is the single shipping app and the only source of truth for saved combos and payloads. It has a launcher activity (`MainActivity`, Material 3 Expressive dashboard, combo editor, trackpad, and a landscape stream deck), but the gateway never depends on the UI: `HidService` is an always-on foreground service that can be started, stopped, and commanded entirely over ADB with the screen off. A separate headless build is no longer maintained — see `docs/prompts/headless-android-app.md` if you want to code your own.

### Library Storage (SSOT)
- Combos and payloads are stored in app-private `context.filesDir/{combos,payloads}.json`.
- Secure payload values live only in `AndroidKeystoreVault`; disk copies store `value: ""`.
- On first launch the app copies legacy files from `getExternalFilesDir(null)` into `filesDir` once. Secure values found in a legacy file are moved into Keystore and the file is rewritten scrubbed.
- External files at `/sdcard/Android/data/com.sj010.ghid/files/{combos,payloads}.json` are a scrubbed mirror for the CLI cache. The app rewrites them on every library mutation and on `cmd=state_export`.
- See ADR-016 and `docs/protocol-spec.md` section 5.

### Service Lifecycle and Notification Channel
The gateway implements `android.app.Service` as an ongoing foreground service:
- **Notification Channel:** ID `ghost_hid_gateway` with `IMPORTANCE_LOW` priority.
- **Service Type:** `ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE` for API 29+ compliance.
- **Auto-restart:** `START_STICKY` with internal restart loop if the Android system reclaims resources.

### Bluetooth HID Profile Implementation
The gateway exposes the HID profile through `android.bluetooth.BluetoothHidDevice`.

#### SDP Service Record
- **Service Name:** `GhostHID Keyboard & Mouse`
- **Description:** `Virtual HID Keyboard + Mouse Gateway`
- **Provider Name:** `Android`
- **Subclass:** `BluetoothHidDevice.SUBCLASS1_COMBO` (`0xC0` — keyboard + mouse composite)

#### HID Report Descriptor
GhostHID uses a standard composite keyboard and mouse report descriptor (ADR-002, ADR-008):

```text
Usage Page: Generic Desktop (0x01)
Usage: Keyboard (0x06)
Collection (Application)
  Report ID: 1
  Usage Page: Key Codes (0x07)
  Usage Minimum: 224, Usage Maximum: 231
  Logical Minimum: 0, Logical Maximum: 1
  Report Size: 1 bit, Report Count: 8
  Input (Data, Variable, Absolute)       -> Modifier byte (Ctrl, Shift, Alt, GUI)
  Report Count: 1, Report Size: 8 bits
  Input (Constant)                       -> Reserved padding byte (0x00)
  Usage Page: LEDs (0x08)
  Usage Minimum: 1, Usage Maximum: 5
  Report Count: 5, Report Size: 1 bit
  Output (Data, Variable, Absolute)      -> LED indicators (Num, Caps, Scroll, Compose, Kana)
  Report Count: 1, Report Size: 3 bits
  Output (Constant)                      -> LED padding bits
  Usage Page: Key Codes (0x07)
  Usage Minimum: 0, Usage Maximum: 101
  Logical Minimum: 0, Logical Maximum: 101
  Report Size: 8 bits, Report Count: 6
  Input (Data, Array)                    -> 6 simultaneous pressed keycodes
End Collection (Application)
```
Total keyboard input report size: 8 bytes.
- Byte 0: Modifiers (Bit 0: Left Ctrl, Bit 1: Left Shift, Bit 2: Left Alt, Bit 3: Left GUI/Win, Bit 4: Right Ctrl, Bit 5: Right Shift, Bit 6: Right Alt, Bit 7: Right GUI).
- Byte 1: Reserved (0x00).
- Bytes 2-7: Up to 6 simultaneous HID usage codes.

### ADB IPC and Intent Routing
The Android application defines `HidCommandReceiver` in `app/src/main/AndroidManifest.xml` with `exported="true"` and `android:permission="android.permission.DUMP"` (ADB shell holds it). `HidService` uses the same permission. The manifest also sets `allowBackup="false"`, `fullBackupContent="false"`, `dataExtractionRules`, and `usesCleartextTraffic="false"`.
The host triggers actions by sending broadcast intents through ADB:

```bash
adb shell am broadcast \
  -a com.sj010.ghid.ACTION_CMD \
  -n com.sj010.ghid/.service.HidCommandReceiver \
  --es cmd "<action>" \
  [--es <param> "<value>"]
```

Supported intent actions and parameters:
| Intent Command (`--es cmd`) | Extra Parameter | Description |
|:----------------------------|:----------------|:------------|
| `connect` | `--es address <MAC>` | Initiates Bluetooth L2CAP connection to target host |
| `disconnect` | none | Closes Bluetooth connection |
| `unpair` | `--es address <MAC>` | Invokes hidden `removeBond` reflection on bonded device |
| `register` | none | Re-registers the Bluetooth SDP application record |
| `lock` (or action `ACTION_LOCK`) | none | Dispatches `Win + L` (`cmd+ctrl+q` on macOS targets) |
| `sleep` | none | System Control Sleep (macOS targets run the sleep combo instead) |
| `type` (or action `ACTION_TYPE`) | `--es text "<string>"` | Translates ASCII characters into down/up report pairs |
| `combo` | `--es keys "<tokens>"` | Executes a saved combo name or ad-hoc sequence on the phone; resolves saved payloads and Keystore secrets. Optional `--es payloads_b64` carries ephemeral JSON overrides |
| `mouse` | `--es action "<token>"` | Emits mouse button or wheel reports (Report ID 2) |
| `media` | `--es key "<token>"` | Consumer-control keys: play/pause, next, prev, volup, voldown, mute |
| `raw` | `--es hex "<hex>"` `[--es id <n>]` | Sends an explicit raw report; Report ID inferred from length when omitted |
| `status` | none | Forces immediate write of current status to flash |
| `stop` | none | Cleans up connections, unregisters SDP, and kills service |
| `combo_save` | `--es name`, `--es sequence`, optional `--es os`, `--es emoji`, `--es description`, `--ez favorite` | Upserts a combo; absent optional extras preserve existing values |
| `combo_fav` | `--es name`, optional `--ez favorite` | Sets favorite, or toggles when absent |
| `combo_delete` | `--es name` | Deletes a combo |
| `payload_save` | `--es name`, `--es type`, `--es value_b64`, optional `--ez secure true` | Upserts a payload; secure values go to Keystore; raw hex validated; `type=raw` with empty value clears |
| `payload_delete` | `--es name` | Deletes a payload and its Keystore entry |
| `state_export` | none | Rewrites internal library files and the scrubbed external mirror |

The library commands are handled synchronously by `HidCommandReceiver` with boundary validation, so `am broadcast` completes after the write. `cmd=combo` resolves saved names and payload references on the phone; `payloads_b64` overrides are ephemeral and never saved.

The service itself is started with no extras at all:

```bash
adb shell am start-foreground-service -n com.sj010.ghid/.service.HidService
```

### State Persistence Protocol
The service writes status snapshots to `/sdcard/Android/data/com.sj010.ghid/files/status.json` whenever connection, pairing, or registration state changes:

```json
{
  "registered": true,
  "connected": true,
  "state": "CONNECTED",
  "target": "LP-TZD-0X114650",
  "address": "38:FC:98:E8:E3:87",
  "os": "windows",
  "os_confidence": "high",
  "detection_method": "hid_led_handshake",
  "updated": "2026-03-28 14:15:22.104"
}
```

The host CLI inspects this file with `adb shell cat <path>` to verify readiness before dispatching keystrokes — it reads exactly one path and falls back to an offline status if the file is missing or malformed (no compatibility probing of legacy locations). The Android UI mirrors the passive host OS fingerprint (ADR-007) into the same `status.json`, from which it picks the OS logo, the default combo filter, and the pinned/most-used scoping.

The same external `files/` directory holds the scrubbed library mirror (`combos.json`, `payloads.json`). The CLI triggers `state_export` and reads those two files to fill its read-only cache at `~/.config/ghid/cache/{combos,payloads,meta}.json`. Schemas and the new library commands are in `docs/protocol-spec.md` section 5.

---

## Host CLI Subsystem (`ghid`)

The host CLI is a Go binary. The Android app is the only source of truth for saved combos and payloads; the CLI is an executor and interface with a read-only mirror cache. See ADR-016.

```mermaid
flowchart TD
    CLIHandler["cli.App (registry in schema.go + handlers in commands.go)"]
    TUI["tui.Model (minimal cached dashboard)"]
    Contract["Envelope + exit codes 0/1/2/3 + schema + dry-run + idempotency"]
    GatewayCtrl["gateway.Controller"]
    Library["library models + validation"]
    Cache["cache.Store (~/.config/ghid/cache, 0700/0600)"]
    Config["config.Store (~/.config/ghid/config.json)"]
    HID["hid parsers and key catalog"]
    ADB["adb.Manager (broadcasts + mirror read)"]

    CLIHandler --> TUI
    CLIHandler --> Contract
    CLIHandler --> GatewayCtrl
    CLIHandler --> Cache
    TUI --> GatewayCtrl
    TUI --> Cache
    GatewayCtrl --> HID
    GatewayCtrl --> ADB
    GatewayCtrl --> Config
    CLIHandler --> Library
    Cache --> Library
    ADB -->|ACTION_CMD broadcasts| Phone["HidCommandReceiver / HidService"]

    classDef ui fill:#E8EAF6,stroke:#3F51B5,stroke-width:2px,color:#1A237E
    classDef domain fill:#E0F2F1,stroke:#009688,stroke-width:2px,color:#004D40
    classDef transport fill:#FFF3E0,stroke:#FB8C00,stroke-width:2px,color:#E65100
    class CLIHandler,TUI,Contract ui
    class GatewayCtrl,Library,Cache,Config,HID domain
    class ADB transport
```

The CLI keeps no library store, credential vault, or sync pusher. Saved combos and payloads live only in the Android app; the CLI cache is read-only and refreshed from the scrubbed external mirror. Library edits go to the phone as synchronous broadcasts (`combo_save`, `combo_fav`, `combo_delete`, `payload_save`, `payload_delete`, `state_export`). The interactive TUI only lists cached items and sends run/type/refresh actions.

---

## Security Model

### Credential Handling
Secure payload values live only on the phone in `AndroidKeystoreVault`. Saved combos reference payloads by name (for example `{USERNAME}`, `{PASSWORD}`); the phone resolves them during `cmd=combo` execution. The CLI never receives or caches secure values. `ghid payloads show` on a secure payload returns `secure_payload_device_only`; `ghid run --dry-run` previews it as `•••••••• (device only)`. Non-secure payloads and combos live in app-private `context.filesDir` storage, while the external mirror is a scrubbed copy for the CLI cache.

### Manual Backup & Restore
Settings > Backup & Restore writes and reads a versioned `ghosthid-backup` JSON file through the Storage Access Framework. Exports include combos, payloads, preferences, pinned favorites, and quick-send history. The file is unencrypted and contains non-secure payload values; secure payload values are always blanked, including copies embedded in combos. Imports validate names, sequences, raw hex, and size limits, show a confirmation summary, merge combos and payloads by name, replace preferences/pins/history, and never import secret values or demote existing Keystore secrets. Because the file is user-chosen and portable, this does not enable Android cloud backup or device transfer.

### Android App Hardening
- Manifest: backup and device transfer are disabled; cleartext traffic is disabled; exported `HidService` and `HidCommandReceiver` require `android.permission.DUMP`.
- `HidCommandReceiver` accepts only an allowlisted set of actions and validates names, emoji, raw hex, base64 values, and sequences at the boundary.
- R8 keep rules cover the manifest components, domain models, and kotlinx.serialization used over ADB.

### Device Pairing and Bluetooth Authentication
- Bluetooth HID runs on standard Bluetooth Classic security mode 4 with Secure Simple Pairing (SSP).
- When pairing for the first time, both the Android phone and the target host display a matching numeric comparison passkey.
- Once paired, link keys are stored in the Android system Bluetooth keystore and the target host's operating system credentials.
- GhostHID does not accept incoming unauthenticated connection requests. The connection is initiated from the phone to a known target MAC address.

---

## Cross-Platform Host Adaptation & Vector Iconography

See [ADR-010](decisions/ADR-010-macos-and-cross-platform-gesture-adaptation.md) and [ADR-011](decisions/ADR-011-quick-send-unified-iconography-and-host-coupling.md).

### Host Target Adaptation
GhostHID supports heterogeneous environments where the target machine may run Windows, macOS, or Linux:
- **Fingerprinting & Auto-Detection**: Bluetooth device names (e.g., `Shubham’s MacBook Air`) automatically configure the initial default target OS to `macOS` (see ADR-007).
- **Dynamic Gesture Resolution**: The virtual trackpad multi-finger gesture subsystem (`TrackpadGesture.kt`) maps 3-finger and 4-finger swipes dynamically based on the current target OS:
  - *macOS*: Mission Control (`ctrl+up`), Show Desktop (`cmd+f3`), Spaces navigation (`ctrl+left`/`ctrl+right`), App Exposé (`ctrl+down`), and Minimize All (`cmd+opt+m`).
  - *Windows*: Task View (`win+tab`), Show Desktop (`win+d`), App Switching (`alt+tab`), Action Center (`win+a`), Minimize All (`win+m`), and Virtual Desktops (`ctrl+win+left`/`right`).
- **Quick Send Adapters & Device-Coupling**:
  - Quick Send placeholders and sequence parsing automatically adapt keyboard shortcut defaults (e.g. `cmd+space` on macOS vs `win+r` on Windows).
  - Quick Send OS target is strictly driven by the active or last-connected target device (`effectiveTargetOs`), removing detached manual toggle controls.
  - When no device is selected (`targetDevice == null`), Quick Send displays the Ghost mascot icon and renders the full send history.

### Canonical Vector Iconography
Generic system/laptop icons are superseded by branded vector silhouettes:
- `ic_os_apple.xml`: Canonical Apple silhouette for macOS targets.
- `ic_os_windows.xml`: Canonical 4-pane silhouette for Windows targets.
- `ic_os_linux.xml`: Canonical silhouette for Linux targets.
- Uniformly rendered via `OsGlyph(os = targetOs, modifier, tint)`.
- Combo identity uses `ComboGlyph(combo, size, tint)`: the combo's optional `emoji` metadata wins, otherwise it delegates to the target OS logo. The same emoji replaces the `[win]` / `[mac]` / `[linux]` badge in `ghid combos list` and the TUI.
- Quick Send header merges the previous toggle pill and lightning bolt into a single 44dp clover container (`ExpressiveShapes.Clover4Leaf`) holding the active `OsGlyph` or `ic_notification_ghost`.

### Inset-Aware PullDownShade Architecture
The pull-down morphing shade (`PullDownShade.kt`) computes travel distance and available surface bounds accounting for both status bar and navigation bar system insets:
`availableHeight = maxHeight - navBarBottom - 16.dp`
This ensures the bottom dock controls never overlap the Android system navigation bar or gesture pill on modern edge-to-edge displays.

### Landscape Ghost Stream Deck
Rotating the phone to landscape replaces the bottom-nav scaffold with `StreamDeckScreen`: an immersive, full-bleed surface that is its own view, not the dashboard collage. It paints eleven expressive tiles edge to edge (`StreamDeckCollage`, `streamDeckSlots()`): the upper band is slots `0..4`, so the dashboard pins (`PinnedFavoritesPolicy`) light up here automatically, and the lower band is slots `5..10` — extra deck-only slots that share the same pin store. Tapping a pinned shape runs its combo; any empty shape opens the shared favorite picker and pins into that slot. A "stream deck" label sits in the top-left corner and a slim three-dot handle lives on the middle of the left edge (`StreamDeckDrawer`). Tapping or dragging that handle slides the payload panel sideways out of the left edge over a dimmed deck; dragging it back or tapping the scrim closes it. Pills flow right-to-left so the most-used pill sits at the panel's right edge, each gets a stable silhouette from the wide-friendly subset of the catalogue, and pills are sorted by `PayloadUsageRepository` dispatch counts (most-used first), then alphabetically. Tapping one types its text or sends its raw HID report.

Every expressive silhouette in the app comes from the official `androidx.compose.material3.MaterialShapes` catalogue (Material 3 `1.5.0-beta02`); `ui/theme/ExpressiveShapes.kt` only converts those normalised `RoundedPolygon`s into Compose `Shape`s.
