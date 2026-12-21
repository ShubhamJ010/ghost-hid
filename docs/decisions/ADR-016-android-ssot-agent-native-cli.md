# ADR-016: Android App as the Only Library SSOT and Agent-Native CLI Contract v2

## Status
Accepted (2026-12-21). Supersedes the CLI-side storage parts of ADR-003, ADR-009, and ADR-015.

## Context
The CLI previously kept its own combo/payload stores (`~/.config/ghid/combos.json`, `payloads.json`), a macOS Keychain vault, a syncer, and TUI studios that duplicated Android app editing and saving. Two writers with two schemas caused drift, pushed secrets through the host, and made the CLI stateful in ways an autonomous agent could not reason about.

## Decision

### 1. Android app is the only source of truth
- Combos and payloads live in app-private storage: `context.filesDir/combos.json` and `context.filesDir/payloads.json`.
- On first launch the app copies legacy files from `getExternalFilesDir(null)` once, then never reads the external copy again.
- Secure payload values exist only in `AndroidKeystoreVault`. Internal and external payload files store `value = ""` for secure entries. Legacy plaintext secure values found on load are moved into the Keystore and scrubbed.
- External files under `Android/data/com.sj010.ghid/files/` are a scrubbed CLI-cache mirror, rewritten synchronously on every library mutation and on `cmd=state_export`.

### 2. CLI is an executor and interface only
- Removed Go packages: `internal/combos`, `internal/payloads`, `internal/vault`, `internal/keychain`, `internal/syncer`.
- New read-only mirror cache: `~/.config/ghid/cache/{combos,payloads,meta}.json` (dir `0700`, files `0600`). The CLI never pushes cache back.
- `sync` refreshes cache from the Android mirror (`android -> cache` only).
- `internal/tui` is a minimal cached-list dashboard (enter=run saved combo, `t`=type, `r`=refresh cache, `q`=quit). Studios were deleted; edit on the phone.
- Execution, payload resolution (including Keystore secrets), and saving all happen on the phone. `save`, `payloads set`, favorites, and deletes are ADB broadcasts handled synchronously by `HidCommandReceiver`.

### 3. ADB library commands
`cmd=combo_save|combo_fav|combo_delete|payload_save|payload_delete|state_export` on `ACTION_CMD`. All inputs are validated at the receiver boundary (name charset/length, raw hex lengths, sequence validation via `ActionSequenceParser.validate`, emoji limits, base64 payload values).

### 4. Agent-native CLI contract v2 (schema `2.0.0`)
- Envelope: `{ok:true,data,meta:{schema_version,cli_version,request_id,latency_ms}}` or `{ok:false,error:{code,message,retryable,...},meta}`.
- Output defaults to JSON when stdout is not a TTY, human output on a TTY. Override with `--format json|table`, `--json`, or `GHID_FORMAT`.
- Exit codes: `0` success, `1` runtime/state/not found, `2` transport (ADB/device), `3` validation/usage/confirmation.
- `ghid schema [command|grammar]` is the single introspection contract; one command registry in `internal/cli/schema.go` drives parsing, help, and schema.
- `--dry-run` on mutating and execution commands resolves steps from cache without dispatching. Secure payloads show `•••••••• (device only)`; unknown refs are marked `resolved_on_phone`.
- Destructive commands require `--yes`; non-TTY/JSON otherwise returns `confirmation_required` (exit 3).
- `--idempotency-key` replays the original response for 10 minutes for mutating commands; reusing a key with different args returns `idempotency_key_reuse`.
- Secure payload rules: `payloads list` omits values and reports `value_location:"android_keystore"`; `payloads show` on a secure payload fails with `secure_payload_device_only`; `payloads set --secure` accepts values from positional arg, `--stdin`, or `GHID_PAYLOAD_VALUE`, base64-encodes them for the broadcast, and never echoes them.

### 5. Android production hardening
- Manifest: `allowBackup="false"`, `fullBackupContent="false"`, `dataExtractionRules` excluding all cloud backup and device transfer, `usesCleartextTraffic="false"`.
- Exported `HidService` and `HidCommandReceiver` remain protected by `android.permission.DUMP` (ADB shell uid holds it). Receiver has a strict action allowlist.
- Added R8 keep rules for manifest components, domain models, and kotlinx.serialization.
- Version bump: Android versionCode 12 / versionName 0.3.0; CLI 0.2.0.

## Consequences
- One writer (the app) for library data; CLI caches are disposable and rebuild with `ghid sync`.
- Agents get stable envelopes, typed error codes, exit classes, dry-run previews, and idempotent retries without host-side secret handling.
- All CLI mutations require the updated Android app and an active ADB connection.
- Cache-only commands (`--offline`, dry-run) still work without a device using the last synced snapshot.

## Agent-native review (14-criterion rubric)

Score: 28/28 (agent-native). All 14 criteria pass (2/2).

- Pass (2): three-audience support, stdout contract (compact JSON when stdout is not a TTY; human text only on TTY), stderr separation, exit code semantics, self-description (top help lists resources; `ghid help <resource>` lists every action with usage, args, flags, tier, dry-run, and idempotency from the command registry; `ghid help <action>` or `<action> --help` shows one action; `ghid schema <action>` returns the typed JSON schema), schema introspection, dry-run on every mutating command (including `sync`), idempotent retries with meaningful `retryable`, non-interactive `--yes`/`confirmation_required`, safety tiers, boundary validation (plus defense-in-depth revalidation in gateway/adb), auth delegation (host-managed ADB + on-device Keystore; no agent auth lifecycle), error recoverability, trust boundary (host config/env vs runtime args).
- Gaps outside the rubric: no streaming progress events, no client-supplied trace header, local 10-minute idempotency ledger, no device-level integration test yet.
- Post-review changes: added resource-group help (`ghid help combos|payloads|devices`) generated from the schema registry to close the self-description gap; added `sync --dry-run` so every mutating command has dry-run; compact JSON output; removed unused fields, dead ADB/Gateway methods, and unused Kotlin helper; fixed TUI payload rows to send `{NAME}`.
