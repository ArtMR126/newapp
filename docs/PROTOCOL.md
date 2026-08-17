# Navee BLE Protocol (ST3 Pro)

Source: reverse-engineered by pepperonas (MIT license, github.com/pepperonas/navee-st3-pro),
reorganized here. Two tiers of confidence below:
- **Confirmed (decompiled source)**: found as an actual `sendCmd(...)` / write call site in
  pepperonas' decompiled official NAVEE app (`reverse-engineering/navee-apk-decompiled`). This is
  the exact byte layout the real app sends, not a guess.
- **Confirmed (device)**: independently verified against a real ST3 Pro over BLE by this project.
- Anything else is unverified — treat it as a starting point, not a guarantee.

Verify against your own scooter before relying on any of this.

## Transport

- Service UUID: `0000d0ff-3c17-d293-8e48-14fe2e4da212`
- Write characteristic: `0000b002-0000-1000-8000-00805f9b34fb`
- Notify characteristic: `0000b003-0000-1000-8000-00805f9b34fb`
- PID embedded in scan record at bytes [6:7], little-endian — used to identify scooter model
  before connecting.

## Frame format

```
55 AA 00 <CMD> [<LEN> <DATA...>] <CHECKSUM> FE FD
```

- Header `55 AA`, footer `FE FD`.
- `LEN`/`DATA` are omitted entirely for zero-payload requests (e.g. `statusRequest()`).
- Checksum = low byte of the sum of every byte from `55` through the last data byte
  (inclusive), i.e. sum(header + reserved-00 + cmd + len + data) & 0xFF.

## Commands

| Byte | Const               | Direction | Notes |
|------|---------------------|-----------|-------|
| 0x30 | CMD_AUTH            | →/←       | Pairing handshake step 1 |
| 0x31 | CMD_AUTH_KEY        | →         | Pairing handshake step 2 (echo decrypted challenge) |
| 0x51 | CMD_LOCK            | →         | 1 byte: 0/1 |
| 0x52 | CMD_CRUISE          | →         | 1 byte: 0/1 |
| 0x53 | CMD_ERS             | →         | 1 byte, one of 0/30/60/90. Confirmed (decompiled `DeviceAfterFragment.P1`) |
| 0x54 | CMD_TAILLIGHT       | →         | 1 byte: 0/1 |
| 0x55 | CMD_MILEAGE_UNIT    | →         | 1 byte: 0=km, 1=mi. Confirmed (decompiled `DeviceMileageUnitActivity`) |
| 0x57 | CMD_AUTO_HEADLIGHT  | →         | 1 byte: 0/1 |
| 0x58 | CMD_SPEED_MODE      | →         | 1 byte: 3=eco, 5=sport |
| 0x5F | CMD_TCS             | →         | 1 byte: 0/1. Confirmed (decompiled `DeviceMoreActionActivity`, literal `95`) |
| 0x60 | CMD_TURN_SOUND      | →         | 1 byte: 0/1 |
| 0x61 | CMD_PROXIMITY_KEY   | →         | 1 byte: 0/1. Confirmed (decompiled `DeviceLockSettingActivity`, literal `97`) |
| 0x6A | CMD_STARTUP_SPEED   | →         | 1 byte, **enum 0-5** (not raw km/h). Confirmed (decompiled `StartupSpeedActivity`) |
| 0x6B | CMD_SPEED_LIMIT     | →         | custom limit toggle, value packed with 0x80 flag bit — this project's own encoding, not independently confirmed against the decompiled source |
| 0x6C | CMD_SOUND           | →         | `[volume 0-100 \| 0x80 if on, language 0=zh/1=en]`. Confirmed (decompiled `SoundEffectActivity`) |
| 0x6D | CMD_LIGHT_CONFIG    | →         | `[lightType, mode]` — lightType 1=ambient/2=logo/3=dayRun, mode 0=off/1=on/2=follow. Confirmed (decompiled `LightControlActivity`) |
| 0x6E | CMD_MAX_SPEED       | →         | `[subkey, value]` — subkey 1=max speed km/h (confirmed device), subkey 2=dual-drive on/off (decompiled only, not used by this app since ST3 Pro is single-motor) |
| 0x6F | CMD_SET_PARAMS      | →         | `[subkey, value]` general settings — see sub-key table below. Also used for the post-auth params blob (opaque, captured per device) right after a successful `CMD_AUTH` |
| 0x70 | CMD_STATUS          | →/←       | full settings snapshot, see below |
| 0x72 | CMD_BATTERY         | →/←       | **defined, response layout NOT decoded yet** |
| 0x73 | CMD_FIRMWARE        | →/←       | ASCII string, NUL-terminated |
| 0x74 | CMD_SERIAL          | →/←       | ASCII string, NUL-terminated |
| 0x76 | CMD_DRIVE_HISTORY   | →/←       | not decoded |
| 0x80 | CMD_WEATHER         | →         | 1 byte: 0/1. Confirmed (decompiled `WeatherMeterActivity`, literal `128`) |
| 0x81 | CMD_SLOPE_SUP       | →         | `[subkey, on/off]` — subkey 1/2/3 = slope support / HDC / PAS (labels inferred from on-screen switch order, not from a string resource). Confirmed command+payload shape (decompiled `SlopeSupActivity`), sub-key-to-label mapping is a best guess |
| 0x90 (-112) | CMD_TELEM_HOME | ←      | pushed periodically at rest: battery %, range, voltage |
| 0x92 (-110) | CMD_TELEM_DRIVE | ←    | pushed periodically while riding: battery %, speed, mileage |

### CMD_SET_PARAMS (0x6F) sub-keys
Confirmed from decompiled `DeviceMoreActionActivity`, `ChargingLimitActivity`,
`ChargingTimeActivity`, `DeviceLockTimeActivity`.

| Sub-key | Meaning | Value |
|---------|---------|-------|
| 1 | timed charging enabled | 0/1 |
| 2 | auto-lock timeout | 1=6h, 2=12h, 3=24h |
| 3 | scheduled charge start time | 4-byte packed timestamp — not implemented in this app |
| 4 | charge limit | one of 80/85/90/95/100 (percent) |
| 5 | low power mode | 0/1 |
| 7 | long range mode | 0/1 |

### CMD_STATUS response (`parseStatus`)
Requires ≥14 bytes for the core fields; later fields are read only if the response is long
enough (see `ScooterModels.parseStatus` for the exact per-field bounds checks). The full field
set and offsets are taken from pepperonas/navee-st3-pro's documented `CMD 0x70` layout, shifted
by **+1 byte** on this unit — confirmed independently by 4 fields (speedMode, locked, cruiseOn/
taillightOn/ersLevel, tcsOn/turnSound, maxSpeed) all matching real on-device behavior at that
offset.

| Offset | Field | Notes |
|--------|-------|-------|
| 2 | speedMode | |
| 3 | locked (bool) | |
| 4 | cruiseOn (bool) | |
| 5 | taillightOn (bool) | |
| 6 | ersLevel | one of 0/30/60/90 |
| 8 | mileageUnit | 0=km, 1=mi |
| 9 | autoHeadlight (bool) | |
| 10 | tyreMonitor (bool) | no write command found anywhere in the official app — tyre-change reminders there are a local phone notification, not BLE |
| 11 | ambientLight | 0=off, 1=on, 2=follow |
| 12 | tcsOn (bool) | |
| 13 | turnSound (bool) | |
| 14 | proximityKey (bool) | NFC unlock |
| 15 | nightMode (bool) | distinct byte from offset 9's `autoHeadlight`; no write command found for it specifically |
| 17 | lightFront | front light level — no confirmed write path |
| 18 | lightRear | rear light level — no confirmed write path |
| 19 | lightSide | side light level — no confirmed write path |
| 20 | startSpeed | enum 0-5, NOT raw km/h |
| 21 | speedLimitConfig | custom speed-limiter value — no separately confirmed write path |
| 22 | soundOn (bit 7) / volumeLevel (bits 0-6) | packed into one byte, see CMD_SOUND |
| 24 | logoLight | 0=off, 1=on, 2=follow |
| 25 | dayRunLight | 0=off, 1=on, 2=follow |
| 26 (if present) | maxSpeed | |
| 32 | chargeLimit | one of 80/85/90/95/100 |
| 33 | lowPowerMode (bool) | |
| 34 | timedChargeOn (bool) | |
| 35 | lockTimeMode | 1=6h, 2=12h, 3=24h — NOT raw seconds |
| 36 | regenBrakeLevel | |
| 37 | weatherDisplay (bool) | |
| 38 | slopeSupRaw | raw bitmask; CMD_SLOPE_SUP writes 3 sub-features into this byte via sub-keys, but which bit maps to which sub-key isn't confirmed, so it's exposed as a raw value |
| 39 | longRangeMode (bool) | |

Everything above now has a command in `NaveeProtocol.kt` and a control in the Settings screen,
**except**: tyre monitor, night mode, per-zone light levels (front/rear/side), custom
speed-limit config, and regen brake level — none of those have a write command anywhere in the
official app's decompiled source either, so they stay read-only diagnostics.

### CMD_TELEM_HOME response (`parseHomeTelemetry`)
Requires ≥8 bytes.

| Offset | Field |
|--------|-------|
| 3 | battery % |
| 7 | remainRange (km) |
| 9-12 | batteryVoltage, 32-bit little-endian |

### CMD_TELEM_DRIVE response (`parseDriveTelemetry`)
Requires ≥14 bytes.

| Offset | Field |
|--------|-------|
| 1 | battery % |
| 3-4 | speed, 16-bit LE |
| 5 | remainRange (km) |
| 6-7 | tripMileage, 16-bit LE |
| 13-14 | totalMileage, 16-bit LE (fallback) |
| 15-18 | totalMileage, 32-bit LE (used if > 0, i.e. once odometer exceeds 16-bit range) |

## Pairing credentials

`CMD_AUTH` needs a 6-byte `deviceId` and a `postAuthParams` blob that are **specific to your
scooter** and generated during a real pairing session — they are not something that can be
derived from the app code alone. To get them for your own scooter:

1. Pair once using an app that already knows how to talk to it (or capture the exchange with
   an Android BLE HCI snoop log while pairing).
2. Note the bytes sent in the `CMD_SET_PARAMS` (0x6F) frame right after a successful auth —
   that payload is your `postAuthParams`.
3. Feed both into `NaveeAuth.saveCredentials(context, deviceIdHex, postAuthParamsHex)` once;
   they're cached in SharedPreferences after that.

## Open questions / not yet implemented

- **CMD_BATTERY (0x72) response layout is unknown.** This is where per-cell voltages, current,
  temperature, and cycle count most likely live, based on how other scooter/BMS protocols are
  structured, but nothing here parses it yet. `ScooterRepository.requestDetailedBattery()`
  sends the request and logs the raw bytes — the next step is comparing raw output against
  known-good reference values (multimeter on the battery, known charge state, etc.) to map
  offsets, the same way `parseHomeTelemetry`/`parseDriveTelemetry` were originally derived.
- **No current/amperage field is decoded anywhere yet**, so motor power (`P = V × I`) can't be
  computed until CMD_BATTERY (or another frame) yields a current reading.
- **CMD_DRIVE_HISTORY (0x76)** is defined but unparsed — likely per-trip logs.
- Units for `speed`/`tripMileage`/`totalMileage` are assumed (km/h tenths, meters) based on
  typical scooter telemetry scaling, not confirmed byte-for-byte against a real device yet.
- Firmware update (DFU) is intentionally **not included**. See project README: the OTA path
  for anything other than stock, vendor-signed firmware images was found non-viable at the
  protocol level in the source research. A generic "flash the stock update the app itself
  offers" flow is a reasonable, safe scope for this project; a patched/modified firmware flow
  is not something to build here.
