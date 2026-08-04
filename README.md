# ScooterHub

Minimal skeleton combining the reverse-engineered Navee BLE protocol into one app:
live connection, auth, status + telemetry polling, settings write commands, and a
raw-frame log to help decode the still-unknown `CMD_BATTERY` response.

Protocol details, offsets, and open questions: [`docs/PROTOCOL.md`](docs/PROTOCOL.md).

## Status

This is a UI skeleton, not a finished app:
- Connect / disconnect, live telemetry (battery %, voltage, speed, trip/total mileage),
  raw frame log — all wired and should work as-is against a real ST3 Pro.
- No settings screens yet (lock/cruise/lights/speed mode) — the repository methods exist
  (`ScooterRepository.setLock()`, `setCruise()`, etc.), just no buttons for them yet.
- No firmware update flow — intentionally out of scope for now, see PROTOCOL.md.
- Detailed battery stats / motor power are NOT implemented — `CMD_BATTERY`'s response
  layout is unknown; the "Request detailed battery" button just logs raw bytes so we can
  decode it together against a real device.

## Before it will connect to anything

You need per-device pairing credentials (`deviceId` + `postAuthParams`) — see
"Pairing credentials" in `docs/PROTOCOL.md`. Without these, `ScooterRepository.connect()`
will scan and connect fine but auth will fail immediately (logged, not crash).

Call once, anywhere before connecting (e.g. in a settings screen or temporarily in
`MainActivity.onCreate`):

```kotlin
NaveeAuth(applicationContext).saveCredentials(applicationContext, "<deviceIdHex>", "<postAuthParamsHex>")
```

## Building

Requires Android Studio (Koala+) or a local Android SDK — this environment has no
Google Maven access, so the project can't be compiled here; it's set up to build the
moment you open it locally.

1. Open the project root in Android Studio.
2. Let Gradle sync (it will pull the Android Gradle Plugin + dependencies from Google Maven
   / Maven Central, both reachable from a normal dev machine).
3. Run on a device with Bluetooth LE — the emulator can't do real BLE.

## Project layout

```
app/src/main/java/com/scooterhub/
  ble/
    NaveeProtocol.kt       — frame format, UUIDs, commands
    ScooterModels.kt       — state/telemetry data classes + parsers
    NaveeAuth.kt            — pairing handshake
    NaveeBleManager.kt      — GATT connection, scan, write queue
    ScooterRepository.kt    — single entry point used by the UI
  ui/
    MainActivity.kt         — minimal test screen
```
