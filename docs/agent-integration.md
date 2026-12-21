# Automation and Agent Integration Guide

`ghid` (0.2.0, schema `2.0.0`) is an agent-native executor and interface. The Android app is the only source of truth for saved combos and payloads. The CLI executes saved combos, runs ad-hoc sequences, and writes library changes to the app over ADB.

## 1. Contract

- Machine output: JSON when stdout is not a TTY. Force with `--json`, `--format json`, or `GHID_FORMAT=json`; force human output with `--format table`.
- Discover everything at runtime: `ghid schema --format json` (all commands, envelope, exit codes, flags), `ghid schema <command> --format json`, `ghid schema grammar --format json` (sequence DSL tokens and OS tags).
- Progressive human help: `ghid help`, `ghid help <resource>` (`combos`, `payloads`, `devices`) lists every action with usage, args, flags, tier, dry-run and idempotency from the same registry, `ghid help <action>` or `<action> --help` shows one action.
- Global flags: `--json`, `--format json|table`, `--serial/-s <serial>`, `--idempotency-key <key>`, `--help/-h`, `--version/-v`.

### Envelope

Success:
```json
{
  "ok": true,
  "data": { "count": 1 },
  "meta": { "schema_version": "2.0.0", "cli_version": "0.2.0", "request_id": "ad885f7e74b1", "latency_ms": 21 }
}
```

Failure:
```json
{
  "ok": false,
  "error": { "code": "not_found", "message": "no saved combo named \"Login\"", "retryable": false },
  "meta": { "schema_version": "2.0.0", "cli_version": "0.2.0", "request_id": "e680ce2a27ac", "latency_ms": 21 }
}
```
Extra error keys (`field`, `next`, `hint`, `context`) are additive context.

### Exit codes

| Exit | Class | Examples |
|---|---|---|
| 0 | success | command completed |
| 1 | runtime / state / not found | `not_found`, `hid_link_disconnected`, `android_rejected`, `secure_payload_device_only` |
| 2 | transport | `transport_error`, `adb_unavailable`, `device_not_found` |
| 3 | validation / usage / confirmation | `validation_error`, `usage_error`, `unknown_command`, `confirmation_required`, `coordinates_not_supported` |

`status` exits `1` while the HID link is disconnected and embeds the status snapshot in `error.context`. Non-JSON mode still prints `Error [code]: message` to stderr.

### Safety

- Safety tiers per command: `read`, `write`, `destructive` (see `schema`).
- Destructive commands require `--yes` in JSON/non-TTY mode; otherwise `confirmation_required` (exit 3). On a TTY without `--yes`, they prompt.
- `--dry-run` validates and resolves cached steps without dispatching or saving. Nothing is sent to the phone.
- `--idempotency-key <key>` on mutating commands: the successful response is cached for 10 minutes and replayed for the same command, key, and arguments. Same key with different arguments returns `idempotency_key_reuse`.
- Secure payload values never reach the CLI cache or command output. Use phone-side payloads for secrets. Ephemeral `--set NAME=VALUE` overrides cross ADB and are logged by the Android app; prefer saved secure payloads.

## 2. Library (Android SSOT)

Storage:
- Phone app-private source of truth: `filesDir/combos.json`, `filesDir/payloads.json`; secure values only in `AndroidKeystoreVault`.
- Phone scrubbed mirror: `/sdcard/Android/data/com.sj010.ghid/files/{combos,payloads}.json`.
- CLI read-only cache: `~/.config/ghid/cache/{combos,payloads,meta}.json` (`0700`/`0600`).

Read commands refresh from the phone mirror unless `--offline`. If the phone is unreachable, they fall back to the cache and report `source: "cache"` and `cache_age_seconds`.

### `ghid status --offline`-free status
`status` returns `registered`, `connected`, `state`, `target`, `address`, `os`, `os_source`, `can_send`, `secure_payloads: "device_only"`, `source_of_truth: "android_app"`, `gateway`, `hid_link`, and `cache` metadata. Exit 0 when connected, 1 when disconnected.

### Combos
```bash
ghid combos list --format json                 # refresh mirror, list from cache
ghid combos list --offline --os macos --format json
ghid combos show "Login" --format json         # combo + resolved steps + payload_refs
ghid run "Open RustDesk" --format json         # execute saved combo on phone
ghid run "Open RustDesk" --dry-run --format json
ghid save "Open Terminal" '{mod+r}{500ms}terminal{Enter}' --desc "Open terminal" --os linux --format json
ghid combos fav "Login" --format json          # pin (use --off false to unpin)
ghid combos delete "Old" --yes --format json
```

### Payloads
```bash
ghid payloads list --format json               # secure entries have no value
ghid payloads show username --format json
printf '%s' 's3cret' | ghid payloads set password --secure --stdin --format json
ghid payloads set WIN_SLEEP 02 --type raw --format json
ghid payloads set username --clear --format json
ghid payloads delete old_name --yes --format json
```
- `payloads set` accepts the value as a positional argument, `--stdin`, or `GHID_PAYLOAD_VALUE`. Use `--stdin` or the env var for secrets.
- `payloads show` on a secure payload returns `secure_payload_device_only`.
- `payloads list` reports `value_location: "android_keystore" | "android_internal_storage"`.

### Execution
```bash
ghid exec '{win+r}{500ms}notepad{Enter}' --format json
ghid exec '{mod+s}' --os macos --dry-run --format json
ghid exec '{ctrl+alt+del}{1s}{Escape}{USERNAME}{Tab}{PASSWORD}{Enter}' --set USERNAME=alice --format json
ghid login --format json                        # runs saved "Login" combo; secrets stay on phone
ghid type "hello" --format json
ghid quick "hello" --format json
ghid quick --raw "02" --format json
ghid raw "cd00" --hold 3s --format json
ghid click left --format json
ghid click double --format json
ghid mouse scroll-up --format json
ghid lock --format json
ghid sleep --format json
```

`ghid click 100 200` returns `coordinates_not_supported` (exit 3): coordinates and cursor movement are not supported. Clicks happen at the resting cursor position.

### Devices, service, sync
```bash
ghid devices list --format json
ghid devices scan --format json
ghid devices add --name "MacBook Pro" --addr "F8:FF:C2:11:22:33" --os macos --select --format json
ghid devices select "MacBook Pro" --format json
ghid devices delete "MacBook Pro" --yes --format json
ghid connect [MAC] --format json
ghid disconnect --format json
ghid unpair --yes --format json
ghid start|stop|restart --format json
ghid sync --format json                         # android -> cache only
ghid doctor --format json
ghid logs --lines 100 --format json
ghid filelog --format json
ghid setup [MAC] --format json
ghid install-apk [path] --format json
```

### Dry-run step model
`run --dry-run`, `exec --dry-run`, `login --dry-run`, and `combos show` return steps:
- `type`: `text`, `raw`, `mouse`, `keyboard`, `payload`, `delay`
- `keyboard`: `token`, `modifier`, `keycode`, `report_hex`
- `payload`: `payload`, `payload_type`, `payload_secure`, `payload_present`, `value_preview`, `resolved_on_phone`
- Secure cached payloads preview as `•••••••• (device only)`; refs missing from cache show `(resolved on phone)` and `resolved_on_phone: true`.
- Dry-run payload includes `dry_run: true`, `dispatched: false`, `os`, `steps`, `payloads`, `payload_refs`, `source`, `synced_at`.

## 3. Recipes

```bash
# Discover commands and grammar, then validate a sequence before sending
ghid schema --json > /tmp/ghid-schema.json
ghid schema grammar --json > /tmp/ghid-grammar.json
ghid exec '{mod+s}{700ms}rustdesk{Enter}' --dry-run --json

# Safe retry for a mutation
ghid save "Deploy" '{mod+r}{500ms}deploy{Enter}' --idempotency-key deploy-2026-12-21 --json

# Check readiness and refresh cache
ghid status --json && ghid sync --json
```

### Error codes to branch on
- `hid_link_disconnected` (retryable, exit 1): run `ghid connect`.
- `transport_error` / `adb_unavailable` / `device_not_found` (retryable, exit 2): fix ADB connection.
- `validation_error` / `usage_error` / `unknown_command` / `coordinates_not_supported` (exit 3): fix arguments; do not retry unchanged.
- `confirmation_required` (exit 3): add `--yes` if the destructive action is intended.
- `not_found` / `secure_payload_device_only` / `android_rejected` (exit 1): read `next`/`message`; refresh with `ghid combos list`.
- `idempotency_key_reuse` (exit 3): use a new key for different arguments.
