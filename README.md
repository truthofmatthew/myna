<p align="center"><img src="docs/banner.png" alt="Myna: one language for your phone and Mac. A black myna with a yellow beak says Hi! on a branch between an Android phone and a Mac"></p>

# Myna

**One language for your phone and Mac.** Myna for Android and Mac brings your phone's texts, calls, clipboard, camera and mic to the Mac, and takes your replies back. Read and answer texts, take and place calls (or let an AI voice take them for you), copy on one device and paste on the other, and use the phone as the webcam and mic in Google Meet, without picking the phone up. On the phone, Myna is also a full messaging app, laid out like Samsung Messages, that you can use next to Samsung's or instead of it.

It's a menu-bar app for the Mac and an app for the phone, talking over Bluetooth, your Wi-Fi or the phone's hotspot with an encrypted connection. No account, no server, no telemetry: nothing goes anywhere but between your two devices. It's like iPhone Mirroring's texts and calls for Android, minus the mirroring.

<p align="center"><img src="docs/screenshots/messages.png" width="720" alt="Myna's Messages window: conversations on the left with unread dots and a Persian one aligned right to left, and a conversation with Sara Karimi on the right"></p>

## What it does

### On the Mac

- **Texts.** Your conversations in a Messages window, with contact names, search and right-to-left Persian and Arabic. Send from the Mac. New texts show a notification with **Reply**, **Mark as Read** and **Delete**.
- **Your whole history.** Myna loads every text on the phone (tested with 40,000), or only the newest 1,000, 5,000 or 20,000 if you pick that in Settings. A bar shows how far it has got. After the first load, a reconnect only fetches what changed, in a few seconds.
- **Clean up in bulk.** ⌘-click, ⇧-click or ⌘A to pick conversations, then mark them read, block the senders or delete them.
- **Blocked numbers.** Block from a conversation or the Blocked Numbers list, unblock, and export the list as CSV. Blocked senders stay out of Messages and don't notify.
- **Find Ads.** Ollama or LM Studio on your Mac, or ChatGPT or Claude with your own key, sorts the senders you've never replied to into advertising or not. You see each one with a confidence and a reason, and block the ones you pick.
- **Settings** (Myna menu › **Settings…**): how many texts to load, which AI Find Ads uses with its key and model, speakerphone for calls, and Open at Login. API keys go in the Keychain.
- **Calls.** An incoming call shows on the Mac with **Answer** and **Decline**; hang up from the menu; call anyone from a conversation's phone button. For calls you answer or place from the Mac, the phone switches to its loudspeaker, so it can stay on the desk (after a one-time `adb` step; see For developers).
- **Two SIMs and codes.** With two SIMs, the dial pad asks which one a call goes out on. Codes like `*10#` run from the Mac too: the network's reply shows in the dial pad, and you answer its menus there.
- **Hear and speak calls on the Mac.** After a one-time USB step, call audio runs through the Mac's mic and speakers, with a dial pad, echo cancelling, adjustable quality and optional recording to ~/Music/Myna Recordings.
- **AI Talk.** With an ElevenLabs agent, an AI voice can talk to the caller for you while you listen in, and hand the call back whenever you like. It records and transcribes what it handles, takes messages, adds calendar reminders, and in **Away** mode answers calls on its own. Give it notes in Settings › AI Talk so it knows what to say.
- **Shared clipboard.** Text and pictures you copy on the Mac land on the phone's clipboard. Copy on the phone and send it back with one tap (see On the phone). Password-manager copies stay on the Mac, and Settings has a switch to turn it off.
- **Camera and mic in Google Meet.** The Chrome (or Edge) extension adds **Myna Front Camera**, **Myna Back Camera** and **Myna Mic** to Meet's device list. The picture turns upright as you rotate the phone.
- **One-time codes.** A text with a verification code gets a **Copy Code** button, and so does its notification; a text with two codes lets you pick one.
- **Easier reading.** A "New messages" line shows where you stopped, a button jumps back to the newest text, links are clickable, and each conversation keeps its unsent draft.
- **Pairing** ends on "Paired with" your phone, so you know it worked.

### On the phone

- **A messaging app like Samsung Messages.** The same big-title list, conversation cards, bubbles, colors and menus as One UI, in the Vazirmatn Soft font, with Persian laid out right to left.
- **Use it next to Samsung Messages, or instead of it.** As a second app it reads and sends. Tap **Set as default** in its Settings and texts arrive in Myna, with notifications you can reply to and mark read; **Switch back** returns to Samsung Messages any time.
- **Conversations.** Pin and reorder; categories, a SIM and unread filter, a scrollbar you can drag through the whole list, search across every text whatever the spelling (تامین finds تأمین), swipe right to call or left to mark read, and select several to move, pin, block or delete.
- **Categories.** Contacts, Banks and Other fill themselves: saved contacts, banks (by sender name or a balance text) and everything else. Make your own with **+**. To move a conversation, long-press it and tap **Move**, or tap the category under the name in a chat; one tap and it's done, and every thread from that sender follows. Long-press a category to rename, hide or delete it, or drag them into order in Edit categories.
- **Chats.** Pictures, video, audio, voice notes, contact cards, a subject line, scheduled messages, quick responses, starred messages, forward, share, details, and a SIM switch for dual-SIM phones. Long chats open instantly and load older messages as you scroll.
- **Copy code.** Texts with a verification code get a **Copy code** button, in the chat and in the notification; a text with two codes lets you pick one. National ID numbers, amounts and phone numbers are left alone.
- **Blocking.** Block from a chat or a selection; the conversation leaves your list. Block phrases, or every sender who isn't a contact. Search the list by number (0912… finds +98 912…), name or words in any of its texts. Tap a blocked number to read its texts; the list puts whoever texted last at the top. Android deletes texts from numbers on the phone's own block list, so tap **Turn on** in Block numbers and spam to let Myna screen calls: it then keeps the list itself, rejects the calls and files the texts there without a notification. **Switch back** returns the numbers to the phone's list; use it before you change the SMS app or remove Myna. When Myna isn't the default, blocks are kept in Myna and move to the phone's own list once it is.
- **Undo, not "Are you sure?".** Deleting goes straight to Trash and blocking happens at once, each with an **Undo** button for a few seconds.
- **Trash** keeps deleted messages for 30 days, one row per contact, so you can restore a whole conversation or a single text.
- **Send as SMS only** (More settings) never sends picture messages: long texts go as several SMS parts and group texts go to each person separately.
- **Send to Mac.** Android only lets the app on screen read the clipboard, so the phone sends with one tap: **Send to Mac** in the text-selection menu or the share sheet (text or a picture), the **Clipboard to Mac** Quick Settings tile, the **Send clipboard** button on Myna's notification, or just opening Myna.
- **Hide the notification.** Android needs one while Myna is connected. Turn on **Hide the connection notification** on the Mac connection screen, then switch off the channel Android opens; Myna stays connected, and a notification shows only when the Mac sends its clipboard.
- **Pairing** with the Mac ends on "Paired with" your Mac and a Done button.

## Screenshots

| | |
| --- | --- |
| <img src="docs/screenshots/ads.png" alt="Find Ads: it uses Ollama with llama3.2 on the Mac; two senders are marked as ads at 97% and 93% and checked, a delivery notice and a bank alert are marked not an ad, and the main button reads Block 2 Senders"> | <img src="docs/screenshots/blocked.png" alt="Blocked Numbers: a list of blocked senders with Unblock buttons, a field to block a number, and Export CSV"> |
| <img src="docs/screenshots/settings.png" width="360" alt="Myna Settings: Texts to load set to All texts, Find Ads using Ollama with llama3.2, and toggles for speakerphone and Open at login"> | <img src="docs/screenshots/loading.png" alt="Messages while loading: a bar at the bottom reads Loading texts from your phone: 12,000 of 40,708"> |
| <img src="docs/screenshots/pair.png" width="320" alt="Pair Phone: a QR code to scan with the phone's camera"> | <img src="docs/screenshots/about.png" width="360" alt="About Myna: the icon, version, and links to GitHub and truthofmatthew.com"> |
| <img src="docs/screenshots/android-copy-code.png" width="320" alt="Myna on the phone: a chat with a New messages divider, and a text with two codes whose Copy code button opens a menu: Copy 482910 and Copy 7731"> | <img src="docs/screenshots/android-settings.png" width="320" alt="Myna on the phone, More settings: delivery reports, text counter, Send as SMS only, and picture message download options"> |

The Mac screenshots use made-up texts: run the Mac app with `-demo messages` (or `loading`, `ads`, `blocked`, `settings`, `about`, `pair`) to see them. The phone screenshots show test texts.

## How it works

- **Pairing.** The Mac shows a QR code; the phone's camera opens Myna with it. The code carries a random key that never leaves the two devices.
- **The connection.** The phone reaches the Mac over Bluetooth first, so texts and calls keep working when the Wi-Fi drops. Otherwise it finds the Mac over Bonjour (or looks for it on its own hotspot); the camera always uses Wi-Fi when it can, because video doesn't fit through Bluetooth. Every message is encrypted with AES-256-GCM using keys derived from the pairing key. The wire format is in [docs/PROTOCOL.md](docs/PROTOCOL.md).
- **Texts** come from the phone's SMS store, the same one Samsung Messages uses, so both apps always show the same conversations.
- **On the phone, Myna works on the same store** whether or not it's the default SMS app, so switching between it and Samsung Messages loses nothing. Pins, stars, categories, drafts, schedules and Trash are Myna's own and stay in its private storage. RCS chat stays in Samsung Messages, because Android doesn't let other apps use it.
- **Delete, mark read and block on the phone** are things only the default SMS app may do. If Myna is the default, it does them straight away. If not, Myna collects them into one batch; you tap a notification on the phone, Myna becomes the SMS app for a moment, applies the batch, and opens Default apps so you can hand the role back. With Samsung Messages, marking read usually skips all that: Myna presses "Mark as read" on Samsung Messages' own notification. This needs Notification access for Myna: search for "Notification access" in the phone's Settings.
- **Calls** go through Android's call service. Apps can't touch call audio, so to hear and speak calls on the Mac, Myna runs a small helper on the phone as adb's shell user, which may: choose **Set Up Call Audio…** in the Myna menu once with the phone on USB (and again after it restarts). Without it you talk through the phone or its loudspeaker. Settings has the call audio quality (16, 12 or 8 kbit/s), a delay buffer and echo cancelling, which also change a call in progress; the dial pad can record a call to ~/Music/Myna Recordings (check that recording calls is allowed where you and the other person are, and tell them). With an ElevenLabs agent set up in Settings › AI Talk, the dial pad can also let the AI talk to the other person for you while you listen in, and take the call back whenever you like. It records and transcribes what it handles, can take messages and add calendar reminders, and in Away mode answers calls itself; the other person's voice goes to ElevenLabs meanwhile ([docs/PROTOCOL.md](docs/PROTOCOL.md), "AI agent on a call"). The details are in [docs/SPIKES.md](docs/SPIKES.md).
- **Camera and mic** are encoded on the phone (H.264 and Opus), passed through the Mac app on `127.0.0.1:8737`, and decoded in the browser by the extension, which offers them to Meet as devices. That's why it needs no virtual-camera driver and no paid Apple developer account.

## Install

Download everything from [Releases](https://github.com/truthofmatthew/myna/releases/latest). Pick the guide that fits you. Not technical? The [step-by-step guide](https://truthofmatthew.com/projects/myna/guide/) ([فارسی](https://truthofmatthew.com/projects/myna/guide/fa/)) explains what Myna is and how to set it up in plain words.

### The simple way

**1. On the Mac** (macOS 14 or later)

- Download [`Myna-mac-AppleSilicon.zip`](https://github.com/truthofmatthew/myna/releases/latest/download/Myna-mac-AppleSilicon.zip) if your Mac has an M1 chip or newer, or [`Myna-mac-Intel.zip`](https://github.com/truthofmatthew/myna/releases/latest/download/Myna-mac-Intel.zip) if it's older. Not sure? Apple menu › About This Mac shows "Chip: Apple M…" or "Processor: Intel".
- Double-click the zip and drag Myna into Applications.
- Open Myna. macOS says it can't check it, because Myna isn't sold through Apple. Click **Done**, go to System Settings › Privacy & Security, scroll down and click **Open Anyway**. You only do this once.
- A small bird appears in the menu bar at the top of the screen. That's Myna. The first time, it also opens a window with a code for the phone.

**2. On the phone** (Android 12 or later; tested on Android 17)

- Point the phone's camera at the code in Myna's window on the Mac and open the link to download the app. No code? Click the bird › **Pair Phone…** › **Phone Needs Myna First**, or download [`Myna-android.apk`](https://github.com/truthofmatthew/myna/releases/latest/download/Myna-android.apk) on the phone yourself.
- Open the file. Android asks whether your browser may install apps; allow it, then tap **Install**.
- **Coming from 0.3.10 or earlier?** The app's Android id changed, so 0.3.11 can't install over it. First, in the old Myna, open Settings and tap **Switch back**: that puts your blocked numbers on the phone's own list, where the new Myna finds them. Then delete the old Myna, install this one, pair it again and set it as default. Your texts stay on the phone. Pins, stars, categories, quick responses, scheduled messages, blocked phrases, the texts Myna caught and its Trash don't move, so write down what you need.
- Phone and Mac need to be on the same Wi-Fi, or the Mac on the phone's hotspot.
- On the Mac, click **Next: Pair** (or the bird › **Pair Phone…**). Point the phone's camera app at the code and tap the link it shows; Myna opens and pairs, and both say "Paired with…". Allow what Myna asks for. Texts and calls are optional; the camera works without them.
- **"App was denied access to SMS"?** Newer Android blocks texts for apps installed from a browser. Tap **OK**, then open the phone's Settings › Apps › Myna › ⋮ › **Allow restricted settings**, and turn on SMS under Permissions.
- To use Myna as your messaging app on the phone, open it, then Settings › **Set as default**. **Switch back** in the same place returns to Samsung Messages.

**3. For Google Meet** (Chrome or Edge)

- Add [Myna from the Chrome Web Store](https://chromewebstore.google.com/detail/myna/bihmphnclododhgmmehjjnkihggnkmgm), or click the bird › **Google Meet Camera…** on the Mac, which opens it. In Edge, allow extensions from other stores if it asks.
- Added the extension from a zip or a folder before? Remove that one, so Meet doesn't list the phone twice.

**Using it**

- **Texts:** click the bird › **Messages…**. Pick a conversation and type. New texts show up as Mac notifications you can reply to.
- **Calls:** an incoming call pops up on the Mac with Answer and Decline. To call someone, open their conversation and click **Call**. You talk through the phone. To have it switch to its loudspeaker on its own, do the one-time step under For developers.
- **Camera in Meet:** keep Myna open on the phone. In a Meet call, open settings › Video and pick **Myna Front Camera (phone)**, and under Audio pick **Myna Mic (phone)**.
- **Ads:** in Messages, click **Find Ads**, choose an AI in Settings, then **Check Senders** (the button shows how many). Tick the ones to block.
- After the phone restarts, open Myna on it once.

### For developers

- **Verify the downloads:** `shasum -a 256 -c SHA256SUMS.txt` against the file in the release.
- **Skip Gatekeeper's prompt:** `xattr -dr com.apple.quarantine /Applications/Myna.app`. The Mac builds are signed with a personal Apple Development certificate and the hardened runtime, not notarized.
- **Sideload with adb:** `adb install --user 0 Myna-android.apk`. `--user 0` keeps a second copy out of Samsung's Dual Apps and Secure Folder.
- **Calls on speaker** need one permission only `adb` can give: `adb shell appops set agha.yehoei.myna MANAGE_ONGOING_CALLS allow`.
- **Answering code menus** needs Android's Accessibility permission: in Myna on the phone, open **Mac connection** › **Answer code menus from the Mac**, then turn Myna on under Installed apps. If Android blocks it, open Settings › Apps › Myna › ⋮ › **Allow restricted settings** first. Myna reads only the phone app's pop-up, and only while a code dialed from the Mac runs. Without it, codes with a single reply still work.
- **Build it yourself:** you need Xcode 16 or later, [XcodeGen](https://github.com/yonaskolb/XcodeGen) (`brew install xcodegen`), Android Studio (for its JDK and SDK) and `adb`.
  - Mac: in `mac/project.yml`, set `DEVELOPMENT_TEAM` and `PRODUCT_BUNDLE_IDENTIFIER` to your own, then run `mac/install.sh`. It builds a Release copy, puts it in `/Applications` and opens it.
  - Phone: in `android/`, run `./gradlew assembleDebug`, then `adb install --user 0 app/build/outputs/apk/debug/app-debug.apk`. The app is Kotlin with Jetpack Compose and Coil; `./gradlew testDebugUnitTest` runs the tests for the MMS encoder and code detection. Release builds are shrunk with R8 and signed only when `local.properties` has `releaseKeystoreProperties=<path to keystore.properties>`; they run noticeably smoother than debug builds. A self-built copy and the downloaded APK use different keys, so uninstall one before installing the other.
  - Extension: load the `chrome` folder unpacked.
- **How the pieces talk:** the phone and Mac find each other over Bonjour (`_myna._tcp`) and talk over one TCP connection of length-prefixed frames, encrypted with AES-256-GCM. The keys come from the pairing key in the QR code, via HKDF. The extension reads camera and mic from the Mac app on `127.0.0.1:8737`. Messages are in [docs/PROTOCOL.md](docs/PROTOCOL.md).

## Known limits

- **Call audio on the Mac needs a USB step** after each phone restart (Myna menu › **Set Up Call Audio…**). Without it, calls are controlled from the Mac but heard on the phone.
- **Copying on the phone isn't automatic.** Android 10 and later don't let a background app read the clipboard, so phone-to-Mac takes one tap. Pictures are capped at 16 MB, and they go over Wi-Fi or the phone's hotspot when the Mac is on it. Over Bluetooth alone a big one takes a while; a notification shows how far it is.
- **One-time codes arrive late on the Mac** unless Myna is the phone's default SMS app: Android 17 hides texts containing one-time codes from other apps for three hours.
- **Picture messages (MMS) aren't reliable yet.** Myna shows the picture messages already on the phone and has its own MMS sender, but on the test phone Android's MMS service couldn't get a mobile data connection, so sending failed. Until that's fixed, send pictures from Samsung Messages, or turn on **Send as SMS only**.
- **No RCS chat.** Android only lets Google's and Samsung's own apps use it.
- **The camera is for Chrome-based browsers.** Zoom, FaceTime and Safari don't see it; a system-wide camera would need a paid Apple developer account.
- **After the phone restarts,** open Myna once; Android doesn't let camera and mic services start at boot.
- **The menu bar icon can be hidden** when the menu bar is full (behind the notch). Open Myna from Spotlight or Finder and its Messages window comes up.
- Tested on a Galaxy S24 FE with Android 17 (One UI 9), two SIMs and 42,000 texts, and macOS 27.

## Your data

Texts, call details, camera and mic go only between your phone and your Mac, encrypted. On the Mac, the camera and mic are served on 127.0.0.1 to the browser extension; web pages are turned away. The Mac keeps a copy of your texts in `~/Library/Application Support/Myna`, with the messages, numbers and names encrypted under a key made from the pairing key, and the block list in its preferences; the pairing key is in the Keychain on the Mac and in Myna's private storage on the phone. On the phone, texts stay in the phone's own message store; Myna's extras (pins, stars, categories, drafts, quick responses, scheduled messages, blocked phrases and the texts they caught, and Trash for 30 days) stay in its private storage and go nowhere. Clipboard text and pictures also go only between the two. The exceptions are AI Talk, which streams the caller's voice to ElevenLabs while the AI handles a call, and Find Ads with ChatGPT or Claude: each sender you never replied to goes to that provider as their number or name and their last three texts (each cut to 200 characters), and only when you press **Check Senders** or **Check Again**. With Ollama or LM Studio, nothing leaves your Mac.

## License

MIT. See [LICENSE](LICENSE).
