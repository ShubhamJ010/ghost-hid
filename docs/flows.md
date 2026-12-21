# GhostHID Execution and Lifecycle Flows

This document details the control flows and execution sequences implemented in GhostHID. The Android app owns saved combos and payloads; the CLI executes and edits through ADB broadcasts.

## 1. Automated Windows Unlock and Login Flow

`ghid login` runs the saved `Login` combo on the phone. Credentials are never sent by the CLI; the phone resolves payload references from its app-private library and Android Keystore.

```mermaid
sequenceDiagram
    autonumber
    actor Operator as Operator / Agent
    participant CLI as ghid CLI
    participant ADB as ADB
    participant Phone as HidService (Android)
    participant Host as Target Windows Host

    Operator->>CLI: ghid login
    CLI->>ADB: am broadcast ACTION_CMD cmd=combo keys="Login"
    ADB->>Phone: Execute saved Login combo
    Phone->>Phone: Resolve {USERNAME} (internal) and {PASSWORD} (Keystore)
    Phone->>Host: HID reports (Ctrl+Alt+Del, Escape, text, Tab, Enter)
    CLI-->>Operator: Envelope {status:"sent", name:"Login", dispatched:true}
```

- The combo sequence is edited in the Android app or with `ghid save`; the CLI does not store credentials or unlock a host-side vault.
- Dry-run mode (`ghid login --dry-run`) resolves steps from the cached mirror without contacting the phone.

## 2. Sequence Parsing and Execution

The Android app parses and executes unified bracket sequences: keyboard chords `{mod+s}`, delays `{700ms}`, literal typed text, mouse actions, raw reports, and payload references `{PASSWORD}` / `{WIN_SLEEP}`. The CLI only validates inputs at the boundary and previews parsed steps from the cache; it does not execute HID steps itself.

```mermaid
flowchart TD
    Input([Sequence or saved combo name]) --> Source{Source}
    Source -->|saved name| Lookup[ComboRepository.find on phone]
    Source -->|ad-hoc| Parser
    Lookup --> Parser[ActionSequenceParser on phone]
    Parser --> Steps[Steps: keyboard, text, delay, mouse, raw, payload]
    Steps --> Validate{Valid for OS grammar?}
    Validate -->|No| Reject[Reject input at boundary]
    Validate -->|Yes| Job[HidService FIFO job queue]
    Job --> Dispatch[Send HID reports over Bluetooth]
    Dispatch --> Complete([Done])

    CacheSide[CLI --dry-run] --> CacheParse[hid.ParseSequenceForOS + cache payloads]
    CacheParse --> Preview[Resolved steps preview; nothing dispatched]
```

### HID Timing Details
- **Keystroke down/up report interval:** 60 ms hold time before zeroing report.
- **Character typing interval:** 25 ms down report hold, 25 ms up report hold (up to 20 characters per second).
- **Mouse click interval:** 45 ms down report hold, 45 ms up report hold.
- **Double click:** Sends two click sequences separated by an 80 ms pause.

---

## 3. Bluetooth Connection and SDP Registration Flow

When the Android service starts, it acquires the Bluetooth HID profile proxy, registers its SDP service record with the local Bluetooth daemon, and connects to the target laptop.

```mermaid
sequenceDiagram
    autonumber
    participant CLI as ghid CLI
    participant ADB as ADB Transport
    participant Receiver as HidCommandReceiver
    participant Service as HidService
    participant BTAdapter as Android BluetoothAdapter
    participant BTDaemon as BluetoothHidDevice Proxy
    participant Host as Target Host Controller

    CLI->>ADB: am start-foreground-service com.sj010.ghid/.service.HidService
    ADB->>Service: onCreate()
    Service->>Service: createNotificationChannel()
    Service->>Service: startForeground(1001, "GhostHID Gateway: Ready")
    Service->>BTAdapter: getProfileProxy(HID_DEVICE)
    BTAdapter-->>Service: onServiceConnected(BluetoothProfile proxy)

    Service->>BTDaemon: registerApp(SDP_SETTINGS, callback)
    BTDaemon->>Host: Broadcast SDP Record ("GhostHID Keyboard & Mouse")
    BTDaemon-->>Service: onAppStatusChanged(registered=true)
    Service->>Service: writeStatusFile("registered": true)

    CLI->>ADB: am broadcast ACTION_CMD --es cmd "connect" --es address "A0:9A:8E:57:36:DA"
    ADB->>Receiver: Dispatch intent
    Receiver->>Service: handleIntent(connect, address)
    Service->>BTDaemon: connect(targetDevice)
    BTDaemon->>Host: L2CAP Connection Request (PSM 0x11, 0x13)
    Host-->>BTDaemon: L2CAP Connection Accepted
    BTDaemon-->>Service: onConnectionStateChanged(STATE_CONNECTED)
    Service->>Service: writeStatusFile("connected": true, "state": "CONNECTED")
    Service->>Service: updateNotification("Connected to target")

    CLI->>ADB: cat /sdcard/Android/data/com.sj010.ghid/files/status.json
    ADB-->>CLI: Return JSON (connected: true)
    CLI-->>CLI: Ready for command dispatch
```

---

## 4. ACPI Sleep Sequence

`ghid sleep` sends `cmd=sleep`. On Windows targets the phone sends the hardware System Control sleep report (`02`, Report ID 3), with automatic 60 ms zero release. On macOS targets the phone runs its saved macOS sleep sequence. The CLI does not count down or stop the service.

```mermaid
sequenceDiagram
    autonumber
    actor Operator as Operator / Script
    participant CLI as ghid CLI
    participant ADB as ADB Transport
    participant Service as HidService
    participant Target as Target Host

    Operator->>CLI: ghid sleep
    CLI->>ADB: Broadcast ACTION_CMD cmd="sleep"
    ADB->>Service: handleIntent(sleep)
    alt Windows target
        Service->>Target: Raw Report 3 (0x02 ACPI sleep)
        Service->>Service: Sleep(60ms)
        Service->>Target: Raw Report 3 release (0x00)
    else macOS target
        Service->>Target: Execute saved sleep sequence
    end
    CLI-->>Operator: Envelope {status:"sent", mode:"sleep", dispatched:true}
```

---

## 5. System Diagnostic Loop (`ghid doctor`)

`ghid doctor` collects ADB, phone, app, Bluetooth, HID link, selected target, and cache checks into one report. It emits the standard JSON envelope (`data.checks`) or a human-readable checklist, and does not require the HID link to be connected.

Checks: ADB executable, Android device online, GhostHID APK installed, phone Bluetooth enabled, HID profile registered, target connected, configured active target. Cache state is reported as `library_cache` (combo count, payload count, `synced_at`).

## 6. Type and Raw Dispatch (`type`, `quick`, `raw`)

All text and raw input goes to the phone as a broadcast. The CLI validates printable ASCII for typing and 2, 4, 8, or 16 hex characters for raw reports; the phone chooses the Report ID from the byte length.

```mermaid
sequenceDiagram
    autonumber
    actor User as Operator / Agent
    participant CLI as ghid CLI
    participant ADB as adb.Manager
    participant Phone as HidCommandReceiver / HidService
    participant Host as Target Computer

    alt Type mode (ghid type / ghid quick)
        User->>CLI: ghid quick "hello"
        CLI->>CLI: Validate printable ASCII
        CLI->>ADB: Broadcast ACTION_CMD cmd="type" text="hello"
        ADB->>Phone: Type each character as key down/up reports
        Phone->>Host: HID Report ID 1
        CLI-->>User: Envelope {status:"sent", mode:"type", chars:5}
    else Raw mode (ghid raw / ghid quick --raw)
        User->>CLI: ghid raw cd00 --hold 3s
        CLI->>CLI: Validate hex length (2/4/8/16)
        CLI->>ADB: Broadcast ACTION_CMD cmd="raw" hex="cd00" [hold_ms]
        ADB->>Phone: Infer Report ID by byte length
        Phone->>Host: HID raw report (6/Raw 4 Consumer 0xCD00)
        CLI-->>User: Envelope {status:"sent", mode:"raw", report_id:4}
    end
```

---

## 7. Payload Reference Resolution Flow

Payload references such as `{USERNAME}`, `{PASSWORD}`, and `{WIN_SLEEP}` are resolved on the phone when the combo runs. The CLI never resolves secure values.

```mermaid
flowchart TD
    Trigger([ghid run / ghid exec]) --> Send[ADB broadcast cmd=combo]
    Send --> Phone[HidService runCombo]
    Phone --> FindCombo{Saved combo name?}
    FindCombo -->|Yes| LoadSeq[Use saved sequence from app-private store]
    FindCombo -->|No| Raw[Use supplied ad-hoc sequence]
    LoadSeq --> Parse[ActionSequenceParser]
    Raw --> Parse
    Parse --> Refs{Payload reference?}
    Refs -->|Yes| Resolve[PayloadRepository.resolve]
    Resolve -->|secure| Keystore[Android Keystore]
    Resolve -->|plain/raw| Internal[filesDir payload store]
    Refs -->|No| Dispatch[Send HID reports]
    Keystore --> Dispatch
    Internal --> Dispatch
```

- Ephemeral `--set NAME=VALUE` overrides cross ADB in base64 JSON and apply only to that run.
- `ghid run --dry-run` uses the cached mirror: secure values preview as `•••••••• (device only)`; refs missing from the cache show `resolved_on_phone`.

## 8. Library Mutation and Cache Sync Flow

The Android app owns the library in app-private `context.filesDir` storage, while secure payload values live only in Android Keystore. The external files under `Android/data/com.sj010.ghid/files/` are a scrubbed mirror. Library writes are synchronous broadcasts handled by `HidCommandReceiver`; reads refresh the CLI cache from the mirror.

```mermaid
sequenceDiagram
    autonumber
    participant CLI as ghid CLI / TUI
    participant ADB as ADB
    participant Receiver as HidCommandReceiver
    participant App as GhostHidApp repositories
    participant Vault as AndroidKeystoreVault
    participant Internal as filesDir (SSOT)
    participant Mirror as Android/data/.../files (scrubbed)
    participant Cache as ~/.config/ghid/cache

    CLI->>ADB: am broadcast ACTION_CMD cmd=combo_save / payload_save / combo_fav / combo_delete / payload_delete
    ADB->>Receiver: Validate boundary inputs, apply synchronously
    Receiver->>App: Save combo or payload
    App->>Vault: Store or clear secure value
    App->>Internal: Write full library (secure value blank)
    App->>Mirror: Write scrubbed mirror

    CLI->>ADB: am broadcast ACTION_CMD cmd=state_export
    ADB->>Receiver: state_export
    Receiver->>App: Re-save current library
    App->>Mirror: Rewrite scrubbed mirror
    CLI->>ADB: cat combos.json + payloads.json
    ADB-->>CLI: JSON snapshots
    CLI->>Cache: SaveMirror (dir 0700, files 0600, meta.json)
```

- `ghid save`, `ghid payloads set`, favorites, and deletes are the separate mutations shown above. The CLI refreshes the cache after a successful mutation.
- `ghid sync` and cache-refreshing reads pull the mirror; the CLI never pushes cache back to the phone.
- `ghid sync --dry-run` previews the refresh without contacting the phone.
