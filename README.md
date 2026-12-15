# Dex Vox for Android

Native Kotlin + Jetpack Compose companion for **Galaxy S21+**, **Galaxy Tab S6**, and **Galaxy Tab S9 Ultra**. Connects **directly to Big Mac** over your private Tailscale or WireGuard network with zero MacBook relay, zero cloud inference, and zero Gemini dependencies.

---

## Verified `westkitty/Dex_Vox` Contract

Inspected `https://github.com/westkitty/Dex_Vox` at verified `main` revision **`7b22ad9ab18e1bf71730db13bb5335ce86b15e28`**:

- Current production service: **Cast Desk / Voice Chamber** (`cast_desk/server.py`, default loopback `127.0.0.1:4298`), launched on Mac via `scripts/install-dex-vox-dock.sh` and `macbook_client/dock/launch.sh`.
- Historical pilot (`macbook_client/launch.py`, ports `11439` / `17860`) is **not** used.

| Domain | Endpoint(s) | Verified Source Paths |
| :--- | :--- | :--- |
| **Health & Readiness** | `GET /api/health`, `GET /api/readiness` | `cast_desk/server.py`, `cast_desk/runtime.py` |
| **Cast & Capabilities** | `GET /api/cast` | `cast_desk/server.py`, `cast_desk/builtin-cast.json` |
| **Voice Shelf & Tiger Guard** | `POST /api/shelf/library`, `POST /api/live/voice-readiness`, `POST /api/shelf/bind`, `POST /api/shelf/tiger-bind` | `cast_desk/server.py`, `cast_desk/shelf.py`, `cast_desk/live.py`, `cast_desk/voice_integrity.py` |
| **Installed Models & Preload** | `POST /api/live/models`, `POST /api/live/prepare-model` | `cast_desk/server.py`, `cast_desk/live.py`, `cast_desk/live-settings.js` |
| **Text Turns** | `POST /api/live/start` (`text_only: true`), `POST /api/live/text`, `POST /api/live/poll` | `cast_desk/server.py`, `cast_desk/live.py`, `cast_desk/live_events.py` |
| **Live Voice & Audio** | `POST /api/live/start` (`text_only: false`), `POST /api/live/utterance` (16 kHz PCM LE base64), `POST /api/live/poll`, `POST /api/live/heard` (`display_dialogue: true`) | `cast_desk/server.py`, `cast_desk/live.py`, `cast_desk/live.js`, `cast_desk/live_events.py` |
| **Session Lifecycle** | `POST /api/live/interrupt`, `POST /api/live/hold`, `POST /api/live/resume`, `POST /api/live/transcript-mode`, `POST /api/live/close` | `cast_desk/server.py`, `cast_desk/live.py` |

All `POST /api/*` requests send `X-Dex-Vox: desk`.

---

## 1. Install the Android Client

Build a debug APK locally from this Gradle project:

```bash
./gradlew :app:assembleDebug
```

The APK is generated at `app/build/outputs/apk/debug/app-debug.apk`. Install it on your Galaxy S21+, Tab S6, or Tab S9 Ultra via USB (`adb install app/build/outputs/apk/debug/app-debug.apk`) or transfer the APK over your private network.

---

## 2. Opt-In Big Mac Bridge Setup (MacBook Powered Off)

Dex Vox (`127.0.0.1:4298`) and Ollama remain bound strictly to loopback on Big Mac. `bigmac_bridge/dex_vox_bridge.py` is a minimal, zero-dependency Python 3.10+ opt-in HTTPS bridge that:

- Binds **only** to Big Mac's private Tailscale or WireGuard IP (refuses `0.0.0.0` and public IPs).
- Authenticates every request with an individually revocable per-device bearer token (stored as SHA-256 hashes only in `~/.dex_vox_bridge/devices.json`, `0600`).
- Identifies Big Mac via a TLS SHA-256 SPKI fingerprint verified on Android before any token is transmitted.
- Allowlists **only** Dex Vox `/api/*` endpoints and **never** exposes Ollama.
- Is **not** auto-activated, creates no LaunchAgents, and changes no router or host settings.

### Step A — Confirm Dex Vox is running locally on Big Mac

Ensure Dex Vox Cast Desk is running on Big Mac at `http://127.0.0.1:4298`.

### Step B — Initialize Big Mac's Bridge Identity (One Time)

Replace `<BIG_MAC_PRIVATE_IP>` with Big Mac's Tailscale (`100.x.y.z`) or WireGuard IP:

```bash
python3 bigmac_bridge/dex_vox_bridge.py init --host <BIG_MAC_PRIVATE_IP>
```

### Step C — Pair Each Galaxy Device Individually

```bash
python3 bigmac_bridge/dex_vox_bridge.py pair \
  --device "Galaxy S21+" \
  --host <BIG_MAC_PRIVATE_IP> \
  --port 4299
```

Copy the single-line JSON bundle printed to stdout (the plaintext token is never saved on Big Mac).

### Step D — Start the Opt-In Bridge in the Foreground

```bash
python3 bigmac_bridge/dex_vox_bridge.py serve \
  --bind <BIG_MAC_PRIVATE_IP> \
  --port 4299 \
  --upstream-port 4298
```

### Step E — Pair on Android

1. Ensure Tailscale or WireGuard is active on the Galaxy device.
2. Open **Dex Vox** -> tap **Pair Big Mac** (or the link icon).
3. Tap **Paste** (or paste the JSON bundle and tap **Fill from bundle**) -> tap **Verify & Connect**.
4. Credentials are encrypted on-device with **Android Keystore (AES-256-GCM)** and excluded from cloud backup.

---

## 3. Revoke a Single Device or Roll Back

List paired devices:

```bash
python3 bigmac_bridge/dex_vox_bridge.py list
```

Revoke one device immediately (other paired Galaxy devices stay active):

```bash
python3 bigmac_bridge/dex_vox_bridge.py revoke --device-id dev-xxxxxxxxxxxx
```

### Complete Rollback on Big Mac

1. Press `Ctrl+C` in the terminal running `dex_vox_bridge.py serve`.
2. Remove bridge state (TLS key, cert, and device list):

```bash
rm -rf ~/.dex_vox_bridge
```

No system settings, LaunchAgents, firewall rules, Ollama configs, or Dex Vox files were modified.

---

## 4. Local Hardware Verification Checklist (`LIVE CONNECTION UNVERIFIED`)

Because the cloud build environment cannot reach your private Big Mac over Tailscale/WireGuard, run these checks on a physical Galaxy device with **your MacBook powered off**:

1. **Two text turns with mic off**:
   - Deny or leave `RECORD_AUDIO` ungranted.
   - Pair Big Mac, open Quick Settings, pick a character (e.g., DexGPT or Shard-God Tiger) and an installed local model, confirm preload reaches **Ready**.
   - Send two text turns and confirm both replies appear in the speaker-labeled dialogue without any mic prompt.
2. **Live voice turn + Mute + Stop**:
   - Select a character with an approved saved voice (for Shard-God Tiger, confirm Live Talk stays blocked with an explanation if the exact saved Tiger voice is unavailable, while text still works).
   - Tap **Start Live Talk**, grant mic permission, speak one turn (wait for auto-pause or tap **Finish Turn**), observe **Listening -> Transcribing -> Thinking -> Speaking** with live waveform and real host audio playback, then tap **Mute** and **Stop**.
   - Confirm Big Mac's Dex Vox and bridge terminal logs show Big Mac handled `/api/live/utterance`, Whisper ASR, Ollama chat, and Voice Shelf audio rendering.
3. **Wrong host identity check**:
   - Edit the last character of the Host Identity SPKI pin in Connection Settings -> tap **Verify & Connect**.
   - Confirm Dex Vox blocks the connection immediately as **Wrong host identity** with expected vs. observed pin.
4. **Dropped connection & draft retention check**:
   - Stop `dex_vox_bridge.py serve` (`Ctrl+C`) on Big Mac.
   - Type a text message and tap **Send** -> confirm the error displays **Big Mac unreachable**, the typed draft stays in the composer, and restarting the bridge + tapping **Reconnect** does **not** automatically resend or duplicate any turn.
