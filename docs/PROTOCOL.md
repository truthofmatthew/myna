# Myna protocol, version 1

The Mac app listens; the phone connects to it. Everything after the handshake (32 bytes from the phone, 16 back) is encrypted.

## Pairing

The Mac shows a QR code with this link:

```
myna://pair?id=<mac id>&n=<mac name>&h=<ip>&p=<port>&k=<key>
```

- `id`: the Mac's random id (UUID string).
- `n`: the Mac's name, URL-encoded, shown on the phone.
- `h`, `p`: the Mac's current IP address and port, a fallback when Bonjour doesn't find it.
- `k`: a random 32-byte pairing key, base64url without padding. The Mac keeps it in the Keychain; the phone keeps it in its private app storage.

The phone's camera app opens the link, and the Myna app saves the pairing. Pair Phone shows the current key. **Make a new code** makes a new key, so phones paired before stop working.

## Finding the Mac

The Mac advertises Bonjour service `_myna._tcp` with TXT record `id=<mac id>`. The phone looks for that service with `NsdManager`, picks the one with its saved id, and falls back to the saved `h:p`.

## Bluetooth

The phone tries Bluetooth first, then Wi-Fi; while the Mac wants the camera, it tries Wi-Fi first, because video doesn't fit through Bluetooth LE.

- The Mac advertises a BLE service whose UUID is its id, with one readable characteristic, `ABDD3056-28FA-441D-A470-55A75A52553A` (Apple's L2CAP PSM characteristic), holding the PSM of an unencrypted L2CAP channel as a u16 little-endian.
- The phone scans for its paired Mac's id, reads the PSM over GATT, and opens an insecure L2CAP channel to it. No Bluetooth pairing in Settings is needed.
- The Mac pipes the channel into its phone listener on `127.0.0.1`, so everything from the handshake on is the same as over Wi-Fi.

## Handshake

1. Phone → Mac: `MYNA` (4 bytes), version `1` (1 byte), 16 random bytes `pn`, then 11 zero bytes. 32 bytes in total.
2. Mac → phone: 16 random bytes `mn`.
3. Both derive two 32-byte keys with HKDF-SHA256, using the pairing key as input key material and `pn || mn` as salt:
   - phone → Mac: info `myna1 phone to mac`
   - Mac → phone: info `myna1 mac to phone`
4. The phone's first frame must be a `hello` message. If the Mac can't decrypt it, the phone isn't paired, and the Mac closes the connection.

## Frames

```
[length u32 big-endian][AES-256-GCM ciphertext + 16-byte tag]
```

- The nonce is 12 bytes: 4 zero bytes, then a u64 big-endian counter. The counter starts at 0 for each direction and goes up by one per frame. No associated data.
- A frame that fails to decrypt closes the connection.
- The largest allowed length is 24 MiB, room for a 16 MiB clipboard picture as base64.

Plaintext starts with a type byte:

| Type | Name | Body |
|---|---|---|
| 1 | message | UTF-8 JSON |
| 2 | video | `[flags u8][pts µs u64][H.264 Annex B]`: flags bit 0 = key frame, bit 1 = config (SPS/PPS) |
| 3 | audio | `[flags u8][pts µs u64][one Opus packet, 48 kHz mono, 20 ms]` |
| 4 | deflated message | UTF-8 JSON in raw DEFLATE (RFC 1951, no zlib header). The phone sends messages over 1 KiB this way once the Mac has sent `caps` with `deflate`. |
| 5 | call audio | One Opus packet: 20 ms of the call, 16 kHz mono, at the `bitrate` the Mac picked (16 kbit/s is about 40 bytes). Phone → Mac the far side, Mac → phone the Mac's mic. |

## Messages

Phone → Mac:

- `{"t":"hello","name":"Galaxy S24 FE","app":1}`: first frame on every connection.
- `{"t":"video","w":1280,"h":720,"rotation":180}`: sent when the camera starts and when the phone turns. `rotation` is the clockwise turn, in degrees, that makes the picture upright. The phone sends frames as the sensor gives them; the viewer turns them.

Mac → phone:

- `{"t":"camera","on":true,"camera":"front"}`: start (or switch) the camera; `"camera":"back"` for the back camera. `{"t":"camera","on":false}` stops it.
- `{"t":"caps","deflate":true,"clips":true}`: sent right after the phone's `hello`: the Mac reads type 4 frames, and answers clips (see Clipboard). A phone that never gets `deflate` sends only type 1.
- `{"t":"keyframe"}`: send a key frame now (a new viewer joined).
- `{"t":"mic","on":true}` / `{"t":"mic","on":false}`.
- `{"t":"ping"}`: every 10 s. The phone answers `{"t":"pong"}`. Either side drops the connection after 30 s of silence. Part of a frame counts as being heard, and the phone also sends `pong` every 10 s while a long frame is arriving, so a picture over Bluetooth doesn't look like silence.

## Text messages

A message object: `{"id":55743,"thread":12,"address":"+989121234567","name":"Sara","body":"…","date":1793968465081,"type":1,"read":true}`.
`type` is Android's: 1 received, 2 sent, 4 sending, 5 failed, 6 queued. `date` is milliseconds since 1970. `name` is the contact name, or missing.

Mac → phone:

- `{"t":"sms.sync","limit":0,"since":0}`: send the newest `limit` texts (0 for all). The Mac sends this after every `hello`. With `since`, the Mac already has every text up to that id (SMS ids only grow): the phone answers with `sms.state`, then only the newer texts as `sms.more` pages.
- `{"t":"sms.send","to":"+989121234567","body":"…","ref":"<uuid>"}`: send a text, from the SIM that got their last text (the phone's default SMS SIM if there isn't one).
- `{"t":"sms.read","address":"…","name":"…","ids":[…]}`: mark a conversation read by pressing "Mark as read" on Samsung Messages' notification for it (needs Notification access on the phone).
- `{"t":"sms.batch","id":"<uuid>","delete":[ids],"read":[ids],"block":["…"],"unblock":["…"]}`: changes only the SMS app may make. The phone saves the batch and shows a notification; when you tap it, Myna takes the SMS role, applies the batch, and opens Default apps so you can pick your SMS app again (an app can't hand the role back itself). An empty batch just reads the phone's block list.

Phone → Mac:

- `{"t":"sms.list","messages":[…],"total":40708,"done":false}`: answer to `sms.sync`: the newest 1,000 texts, newest first. It replaces the Mac's list.
- `{"t":"sms.more","messages":[…],"total":40708,"done":false}`: the rest of the history after `sms.list`, 1,000 texts per message, newest first. The Mac adds these without notifying. `total` is how many texts the phone will send in all; `done` is true on the last page.
- `{"t":"sms.state","ids":[…],"unread":[…],"names":{"+98912…":"Sara"},"new":12}`: answer to `sms.sync` with `since`: the ids of the newest `limit` texts still on the phone, which received ones are unread, what the senders are called in the contacts now, and how many newer texts follow. The Mac drops texts not in `ids`.
- `{"t":"sms.new","messages":[…]}`: messages that appeared since the last list, received or sent (including ones typed on the phone).
- `{"t":"sms.sent","ref":"<uuid>","ok":true}`: the carrier accepted (or refused) a text the Mac asked to send.
- `{"t":"sms.read.done","ids":[…],"ok":false}`: no notification to press; the Mac adds the ids to its next batch.
- `{"t":"sms.batch.done","id":"<uuid>","deleted":[ids],"blocked":["…"]}`: the batch ran; `blocked` is the phone's whole block list afterwards.
- `{"t":"sms.error","error":"…"}`: texts aren't available, for example because SMS permission wasn't granted.

## Calls

Control only: the conversation stays on the phone (or earbuds connected to it). macOS 27 won't let an app carry call audio, and Android won't let one relay it.

Phone → Mac:

- `{"t":"call.state","state":"ringing","number":"+98912…","name":"Sara"}`: sent on every change. `state` is `ringing` (incoming), `dialing` (outgoing, not answered yet), `active`, or `idle` (no call). `number` and `name` may be missing.

Mac → phone:

- `{"t":"call.answer","speaker":true}`: answer the ringing call; with `speaker`, switch to the loudspeaker once it's connected.
- `{"t":"call.end"}`: decline a ringing call, or hang up.
- `{"t":"call.dial","number":"+98912…","speaker":true}`: place a call; `speaker` as above. `"sim"` is one of the ids from `call.sims`; without it the phone uses its own default. A `number` that is a code (starts with `*` or `#`, ends with `#`) runs on the network instead, answered with `call.code`.
- `{"t":"call.sims","sims":[{"id":1,"name":"Hamrah"}]}` (phone → Mac): the phone's active SIMs, sent on connect. With more than one the Mac asks which to use.
- `{"t":"call.code","state":"menu","text":"…"}` (phone → Mac): how a code like `*10*327#` is going. `running`: waiting for the network; `menu`: `text` waits for an answer; `done`: `text` is the final answer; `failed`: `text` says why.
- `{"t":"call.code.answer","text":"1"}` and `{"t":"call.code.end"}`: answer the menu, or cancel it (and close the last message on the phone). Menus need Myna's accessibility service on the phone; without it only codes with a single answer work.
- `{"t":"call.dtmf","digit":"1"}`: play a keypad tone (`0`–`9`, `*`, `#`) on the connected call, for menus like "press 1". Needs the in-call service, like the speaker switch.
- `{"t":"call.speaker","on":false}` (phone → Mac): whether the switch to the loudspeaker worked.
- `{"t":"call.error","error":"…"}` (phone → Mac): a call permission is missing, or Android refused.

## Call audio

Apps can't touch a cell call's audio, but adb's shell user holds `CALL_AUDIO_INTERCEPTION`. So a helper, `CallAudioHelper` in the Android app, runs as the shell user: the Mac's **Set Up Call Audio…** starts it over adb with `app_process`, and it keeps running until the phone restarts.

- Myna writes a random 32-byte token to its own folder in shared storage (`Android/data/agha.yehoei.myna/files/call-audio-token`), which the shell user can read and other apps can't, and listens on `127.0.0.1:47124`. The helper connects, sends the token, and Myna drops it if the token is wrong.
- Between them, both ways: `[type u8][length u16][body]`. Myna → helper: 1 start, 2 stop, 3 audio (16 kHz 16-bit PCM), 5 tune; start and tune carry the delay buffer as a u16 count of 20 ms frames. Helper → Myna: 3 audio, 4 ended (body: why, may be empty).
- On start the helper opens `AudioManager.getCallDownlinkExtractionAudioRecord` and `getCallUplinkInjectionAudioTrack`; Myna encodes and decodes Opus and passes it to and from the Mac as type 5 frames.
- Delay stays bounded: each side keeps at most 200 ms of call audio waiting (Myna before the link, the helper before the call, the Mac before its speakers) and drops the oldest past that, so a slow link costs a gap rather than a growing lag.

Messages:

- `{"t":"call.audio.ready","on":true}` (phone → Mac): the helper is connected; `false` when it goes away.
- `call.answer` and `call.dial` take `"audio":true` when the Mac wants to carry the call, `"bitrate"`: the Opus bitrate for both ways (16000, 12000 or 8000 from the Mac's Settings; the phone accepts 6000 to 32000), and `"buffer"`: the delay buffer in ms (40, 80 or 160), how much audio each side holds after a gap before playing.
- `{"t":"call.audio.tune","bitrate":12000,"buffer":40}` (Mac → phone): the same settings changed during a call; the phone starts a new encoder (a 20 ms blip) and passes the buffer to the helper. About a second after the call goes off-hook the phone starts the helper and sends `{"t":"call.audio","on":true}`, and the Mac starts playing and capturing (with voice processing, so its speakers don't echo back). Without the helper it sends `call.error` and falls back to the loudspeaker if `speaker` was set.
- `{"t":"call.audio","on":false}` (phone → Mac): the audio stopped during the call.

### AI agent on a call

The phone and the link don't change: this all happens on the Mac (`VoiceAgent.swift`, `CallAudio.swift`). With an ElevenLabs API key (Keychain, service "Myna AI", account "ElevenLabs") and agent ID in Settings › AI Talk, the dial pad's **Let the AI Talk** hands an active call to the agent:

- The Mac asks `GET https://api.elevenlabs.io/v1/convai/conversation/get-signed-url?agent_id=…` with the `xi-api-key` header, then opens the returned `wss://` URL (ElevenLabs' Agents WebSocket) and sends `{"type":"conversation_initiation_client_data"}`, without which the agent never speaks. The first message and instructions typed in Settings › AI Talk go in it as `conversation_config_override.agent.first_message` and `.prompt.prompt` (an empty one keeps the agent's own); the agent has to allow overriding both, or ElevenLabs closes the socket and the dial pad says why.
- The agent's first message, `conversation_initiation_metadata`, names its audio formats. Both must be `pcm_16000` (16 kHz 16-bit little-endian mono, the call's own rate, so nothing is resampled); otherwise the Mac hangs up on the agent and says to change them in the agent's settings.
- Each decoded 20 ms of the far side goes up as `{"user_audio_chunk":"<base64 PCM>"}`. `audio` events' `audio_base_64` is queued, and each 20 ms of the Mac's mic sends 20 ms of it into the call instead of the mic (silence when the queue is empty), through the same Opus encoder. `interruption` empties the queue; `ping` gets `{"type":"pong","event_id":…}`.
- Right after hello the Mac sends `{"type":"contextual_update","text":…}` with the caller's name and number, the local time with its UTC offset (so "tomorrow at 5" becomes a real date), and Settings › AI Talk's "What it knows".
- **Listen in** plays both sides on the Mac meanwhile; off, the Mac stays quiet.
- **Recording and transcript:** handing a call to the AI starts recording it (if it isn't already) to ~/Music/Myna Recordings, the agent's voice where yours would be. `user_transcript` and `agent_response` events, the actions below, and how it ended go into a `.txt` of the same name, one timed line each.
- **Actions** are ElevenLabs client tools defined on the agent with these names; the Mac runs them (`AgentActions.swift`) and answers `client_tool_call` with `{"type":"client_tool_result","tool_call_id":…,"result":…,"is_error":…}`:
  - `add_calendar_event` `{title, start (ISO 8601 with offset), minutes?, notes?}`: an event with an alert at its start in the default calendar (write-only calendar access, asked when the AI Talk tab opens).
  - `take_message` `{message, callback_number?}`: a notification on the Mac and a line in the transcript.
  - Hanging up is ElevenLabs' built-in `end_call` system tool, which closes the socket.
- **Take the Call Back**, the call ending, or the socket closing (the agent hanging up, a refused key, a dropped connection) ends the conversation and puts the mic back on the call; the dial pad says why.
- **Away** (menu bar or Settings › AI Talk): a call still ringing after the set delay (5, 10, 20 or 30 s) is answered on the Mac if call audio is ready and an agent is set, and handed to the AI once its sound is on. When the AI's conversation ends on an away call, the Mac hangs up instead of opening the mic.

## Clipboard

Both ways: `{"t":"clip","text":"…"}` or `{"t":"clip","image":"<base64>","mime":"image/png"}`. The receiver puts it on its clipboard; on the phone a picture is a file under the cache's `clip/` folder, offered through Myna's FileProvider.

- **Mac → phone** is automatic: the Mac checks `NSPasteboard.changeCount` once a second, which never triggers macOS's paste prompt, and reads the clipboard only when it changed and sync is on (Settings › General). It skips `org.nspasteboard.ConcealedType` (password managers), and a picture when a file URL is on the clipboard (Finder copies carry the file's icon). Text over 200,000 characters or a picture over 16 MiB stays on the Mac. Writing what the phone sent updates the saved `changeCount`, so it doesn't go back.
- **Phone → Mac** needs window focus, because Android 10 and later only let the focused app read the clipboard. `SendToMacActivity` is a transparent activity that reads in `onWindowFocusChanged`; it opens from `PROCESS_TEXT`, `SEND` (text or `image/*` in `EXTRA_STREAM`), the Quick Settings tile (`startActivityAndCollapse(PendingIntent)`), and the connection notification's **Send clipboard**. Opening Myna sends the clip too, if it isn't the last one that crossed.
- **Answer.** With `clips` in `caps`, the Mac answers each clip with `{"t":"clip.got","ok":true}`, or `false` if clipboard sync is off or it can't read the clip. The phone says a clip arrived only after that.
- **Pictures over Wi-Fi.** While the main connection is Bluetooth, the phone first tries a second connection over Wi-Fi or its hotspot for a picture: the usual handshake, then the `clip` as the first message instead of `hello`. The Mac answers on it and keeps the main connection; the phone closes it. If the Mac isn't reachable that way, the picture goes over Bluetooth.

## Mac to Chrome

The Mac app serves the streams on `http://127.0.0.1:8737` for the Chrome extension. It answers `403` to anything a web page could send: a `Host` other than `127.0.0.1:8737` or `localhost:8737`, an `Origin` that isn't `chrome-extension://…`, or a `Sec-Fetch-Site` other than `none`. The extension's own fetches carry no `Origin` and `Sec-Fetch-Site: none`.

- `GET /video?camera=front|back`
- `GET /audio`

Each response streams a 4-byte codec id (`h264` or `opus`), then 12-byte packet headers, the same framing scrcpy 5 uses:

- Header with the top bit set: session packet with no payload. Its first u32 is `0x80000000 | rotation` (rotation in degrees: 0, 90, 180, 270), followed by width u32 and height u32 of the frames as sent, before turning.
- Otherwise `[pts u64][size u32]` then the payload. Bit 62 of the pts field = config, bit 61 = key frame.
