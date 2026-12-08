# Remote Control

Remote Control shows a program's terminal on a second device. You write and run code on one device, the **Developer** (for example a phone). Another device, the **Runner** (for example a tablet), shows the program's output full screen, and its keyboard types into the program.

- The program always runs on the Developer. Only its terminal travels: the bytes it prints, the keys typed on the Runner, and the Runner's terminal size.
- No source code is sent, and the Runner needs no toolchain.
- Only programs started with **Run** are shown on the Runner. An interactive shell is never shown there.

[العربية أدناه](#التحكم-عن-بعد)

## User guide

### On the Runner (the second screen)

1. Install the same version of zakdroid-code as on the Developer.
2. Open **Settings → Remote Control** and turn on **Use this device as a Runner**.
3. The screen shows a QR code, an 8-character code, the address (IP : port) and a short fingerprint. The code changes every 2 minutes, after it is used once, and after 3 wrong tries.
4. Keep this screen open. The Runner accepts connections only while this screen is in the foreground. Leaving it, switching apps or locking the screen closes the connection.
5. To stop, tap **Exit**.

### On the Developer (where you write code)

1. Connect both devices to the same Wi-Fi, or turn on the hotspot of one and connect the other to it.
2. Open **Settings → Remote Control → Connect to a Runner** (or the Command Palette: *Remote Control: Connect to a Runner*).
3. Tap **Scan QR code** and scan the Runner's code. The camera is asked for only now.
   - Or type the IP address, port and code shown on the Runner and tap **Connect**. Both screens then show five words. Tap **They match** on both devices only if every word is the same.
   - Runners found on the network are listed under **On this network**. Tapping one fills in its address (you still type its code), or connects at once if it was paired before.
4. Open a C, C++ or Python file and tap **Run** (or press F5). The program's terminal appears on the Runner. Use the arrow next to Run for **Run on this device**.
5. The Runner shows *Process exited with code X in Y ms* when the program ends.

Paired devices are remembered on both sides. They reconnect without a new code. You can remove them in **Settings → Remote Control**.

### Swap roles

When two paired devices are connected, either one can tap **Swap roles** (Runner: top bar; Developer: Connect to a Runner screen, or the Command Palette *Remote Control: Swap Roles*). The other device asks for confirmation. After **Swap** on both sides:

- The Developer becomes the Runner and the Runner becomes the Developer. No QR code or code is needed: each device copies the peer it already authenticated over the live TLS link into its other trusted list.
- The new Runner opens its listener and sends its port in `SWAP_READY`. The new Developer reconnects to the same IP with its trusted certificate.
- The new Developer runs programs with **its own** toolchain and **its own** files. No source files are transferred.
- If the device that would become the Developer has no toolchain installed, the swap is blocked and it shows **Install toolchain**. A request to such a device is refused automatically with that reason.
- If both tap Swap at the same moment, that counts as agreement.

### If it does not connect

| Message | What to do |
|---|---|
| Runner not found. Your Wi-Fi may block devices from talking to each other (common on university networks). Try a phone hotspot, or enter the IP by hand. | Many public and university networks isolate devices. Use a phone's hotspot. |
| Both devices need the same zakdroid-code version (this: X, other: Y). | Update the older app. |
| Wrong code / The code has expired | Type the code that the Runner shows now. |
| The Runner's identity does not match | Scan the QR code again. If it keeps happening, another device may be pretending to be the Runner. |
| Connection lost / Disconnected after 10 minutes without activity | Connect again. Trusted devices reconnect without a code. |

## Design

- Module `:remote` (Android library, Hilt). It depends on `:terminal` only, never on `:runtime`.
  - `protocol/`: frames and messages. `pairing/`: one-time secrets, fingerprints, words, QR payload. `net/`: TLS, connections, the Runner and Developer state machines. `android/`: Keystore key, trusted devices, mDNS discovery, `RemoteCoder` (app-wide singleton), `RunnerSession`.
- Screens are in `:app` (`ui/remote`): `RunnerScreen`, `ConnectRunnerScreen`.
- The hook in the vendored Termux `TerminalSession` (marked `// zakdroid:`) adds an output listener, a size override and a display-only session. `TerminalSessionManager.mirror(...)` uses it for Run sessions only.
- On Run with a Runner connected, the Developer opens the Run session as usual and calls `RemoteCoder.mirror(id, title)` before the program has printed anything. The Developer then sends `RUN_STARTED`, the output, and `EXIT{code, millis}`. The run script ends with the program (`exit "$status"`), so the Runner never sees a shell prompt.
- While mirrored, the program's pty takes the Runner's size (`RESIZE`). Afterwards the Developer's own view size applies again.

### Network and protocol

- One TCP connection with TLS 1.3 only, and mutual authentication. Each device has an EC P-256 key pair in the Android Keystore with a self-signed certificate, created once.
- Frames: `[u32 length][u8 type][payload]`, with a size cap per type (OUTPUT ≤ 16 KiB, INPUT ≤ 4 KiB). The length is checked before memory is allocated.
- Types: `HELLO{protocolVersion, appVersionCode, deviceName}`, `AUTH{method, secret}`, `AUTH_OK`, `SAS_COMMIT`, `SAS_NONCE`, `CONFIRM`, `RESIZE{cols, rows}`, `OUTPUT`, `INPUT`, `RUN_STARTED{title}`, `EXIT{code, millis}`, `PING`, `PONG`, `BYE{reason}`, `ERROR{code, a, b}`, and (protocol version 2) `SWAP_REQUEST`, `SWAP_ANSWER{declined | accepted | no toolchain}`, `SWAP_READY{port}`.
- Both sides send `HELLO` first. If the versions differ, both refuse and show both versions.
- Any frame that is not expected in the current state closes the connection (`ERROR{PROTOCOL}`).
- Keep-alive: `PING` every 15 s, lost after 45 s of silence. The connection closes after 10 minutes without terminal traffic. The Runner drops INPUT above 8 KiB/s (16 KiB burst, 100 frames/s).
- Discovery: `NsdManager`, service `_zakdroid._tcp`, with a TXT record `fp` (the certificate fingerprint). The Developer holds a `MulticastLock` only while its Connect screen is open. Discovery is only a convenience; it never grants trust.

### Pairing

| Path | How the Developer proves itself | How the Developer knows the Runner |
|---|---|---|
| QR code | One-time 128-bit token | The Runner's certificate fingerprint (SHA-256) from the QR code is pinned |
| By hand | One-time 8-character code (31 symbols, ~40 bits), at most 3 tries per code | Both screens show 5 words derived from both certificates and both nonces (commit, then reveal); both users confirm |
| Paired before | Its certificate is in the Runner's trusted list | The Runner's fingerprint from the trusted list is pinned |

Tokens and codes are single-use and expire after 2 minutes. Three wrong secrets issue new ones. The whole handshake, including the word comparison, must finish within 2 minutes.

## Threat model

**Protected against**

- *Eavesdroppers on the Wi-Fi.* Everything is inside TLS 1.3.
- *Someone else on the network connecting to the Runner.* They need the current one-time token or code. The code allows 3 tries, then changes. It expires after 2 minutes and works once. A device that paired before needs its private key, which stays in the Android Keystore.
- *A fake Runner (man in the middle).* With the QR code, the Developer pins the Runner's certificate. When typing the code, the five words differ unless the attacker guesses a 30-bit value. The commitment stops the attacker from adjusting its nonce after seeing the other one.
- *A malicious peer sending garbage.* Frame sizes are capped before allocation, decoders reject trailing bytes and out-of-range values, unexpected frames close the connection, input is rate-limited, and the send queue is bounded.
- *A forgotten open port.* The Runner listens only while its screen is in the foreground, accepts one Developer at a time, and closes after 10 minutes without activity or when the screen locks.

**Not protected against / accepted**

- A Runner shows everything the program prints, and its user can type anything into the program. Pair only with devices you control.
- Someone who can see the Runner's screen can read the code or scan the QR code within its 2-minute lifetime.
- Discovery (mDNS) reveals the Runner's device name and fingerprint on the local network while its screen is open.
- A rooted or compromised device is out of scope.
- Wi-Fi networks that isolate clients block the feature. Use a hotspot.

## Manual two-device checklist

Run this on two real devices with the same build (for example a phone and an Honor Pad 10). Check each step in portrait and landscape, and once with the app in Arabic.

1. Fresh install on the Runner, toolchain **not** installed. Settings → Remote Control → turn on Runner mode. The QR code, code, address and fingerprint appear, and no toolchain sheet is shown.
2. On the Developer, Connect to a Runner → Scan QR code. The camera permission is asked only now. Both show "Connected".
3. Run a C program that prints and reads a number (`scanf`). The output appears on the Runner. Type the number on the Runner's keyboard and with the touch key row. The program gets it.
4. Rotate the Runner. The program's output wraps to the new width (a Python program that prints `os.get_terminal_size()` shows the Runner's size).
5. When the program ends, the Runner shows "Process exited with code 0 in … ms" and no shell prompt. On the Developer, the terminal returns to its own size.
6. Long-press Run on the Developer during a long program. It stops, and the Runner shows the exit line.
7. The arrow next to Run → Run on this device. The program runs only on the Developer.
8. Lock the Runner's screen. The Developer shows "Connection lost" or "The other device closed the connection". Unlock: a new code is shown. The Developer reconnects from Paired Runners without a code.
9. Manual pairing: type IP, port and code. Both screens show the same five words. "They differ" on one side cancels on both.
10. Type a wrong code 3 times. The code on the Runner changes.
11. Install a different version on one device. Both show "Both devices need the same zakdroid-code version (this: X, other: Y)".
12. On a network that isolates clients (or with the Runner on another network), connecting shows "Runner not found …".
13. Settings → Remote Control → remove the paired device on the Runner. A reconnect from the Developer shows "The Runner no longer knows this device".
14. Leave both connected without activity for 10 minutes. Both disconnect with the idle message.

---

<div dir="rtl">

## التحكم عن بُعد

يعرض «التحكم عن بُعد» طرفية برنامجك على جهاز ثانٍ. تكتب الشيفرة وتشغّلها على جهاز البرمجة (مثل الهاتف)، ويعرض المُشغِّل (مثل جهاز لوحي) ناتج البرنامج بملء الشاشة، وتكتب لوحة مفاتيحه في البرنامج.

- يعمل البرنامج دائمًا على جهاز البرمجة. لا ينتقل إلا ما يخص الطرفية: ما يطبعه البرنامج، والمفاتيح المكتوبة على المُشغِّل، ومقاس طرفية المُشغِّل.
- لا تُرسَل الشيفرة المصدرية، ولا يحتاج المُشغِّل إلى سلسلة الأدوات.
- لا يظهر على المُشغِّل إلا البرامج التي تبدأ بزر «تشغيل»، ولا تظهر عليه الصدفة التفاعلية أبدًا.

### على المُشغِّل (الشاشة الثانية)

1. ثبّت إصدار zakdroid-code نفسه المثبت على جهاز البرمجة.
2. افتح **الإعدادات ← التحكم عن بُعد** وفعّل **استخدام هذا الجهاز كمُشغِّل**.
3. تعرض الشاشة رمز QR ورمزًا من 8 أحرف والعنوان (IP : المنفذ) وبصمة قصيرة. يتغير الرمز كل دقيقتين، وبعد استخدامه مرة واحدة، وبعد 3 محاولات خاطئة.
4. أبقِ هذه الشاشة مفتوحة، فالمُشغِّل لا يقبل الاتصال إلا وهي في المقدمة. مغادرتها أو الانتقال إلى تطبيق آخر أو قفل الشاشة يقطع الاتصال.
5. للإيقاف، اضغط **خروج**.

### على جهاز البرمجة

1. صِل الجهازين بشبكة Wi-Fi نفسها، أو شغّل نقطة الاتصال في أحدهما وصِل الآخر بها.
2. افتح **الإعدادات ← التحكم عن بُعد ← الاتصال بمُشغِّل**.
3. اضغط **مسح رمز QR** وامسح رمز المُشغِّل. لا يُطلب إذن الكاميرا إلا الآن.
   - أو اكتب عنوان IP والمنفذ والرمز الظاهرة على المُشغِّل واضغط **اتصال**. ستعرض الشاشتان خمس كلمات. اضغط **متطابقة** على الجهازين فقط إذا تطابقت كل الكلمات.
4. افتح ملف C أو C++‎ أو Python واضغط **تشغيل** (أو F5). تظهر طرفية البرنامج على المُشغِّل. استخدم السهم بجوار زر التشغيل لاختيار **التشغيل على هذا الجهاز**.
5. عند انتهاء البرنامج يعرض المُشغِّل: «انتهت العملية بالرمز X خلال Y ملّي ثانية».

يتذكر كل جهاز الأجهزة المقترنة، فتعيد الاتصال دون رمز جديد. ويمكن إزالتها من **الإعدادات ← التحكم عن بُعد**.

### تبديل الأدوار

عندما يكون جهازان مقترنان متصلين، يمكن لأي منهما الضغط على **تبديل الأدوار**، ويطلب الجهاز الآخر التأكيد. بعد الموافقة يصبح جهاز البرمجة مُشغِّلًا ويصبح المُشغِّل جهاز برمجة، دون مسح رمز QR جديد، ويُعاد الاتصال في الاتجاه الجديد.

- يشغّل جهاز البرمجة الجديد البرامج بسلسلة أدواته وملفاته هو، ولا تُنقل أي ملفات مصدرية.
- إذا لم تكن سلسلة الأدوات مثبتة على الجهاز الذي سيصبح جهاز البرمجة، يُمنع التبديل وتظهر رسالة واضحة مع زر **تثبيت سلسلة الأدوات**.

### إذا تعذّر الاتصال

- «تعذّر العثور على المُشغِّل…»: كثير من شبكات الجامعات والشبكات العامة تعزل الأجهزة. استخدم نقطة اتصال هاتف أو أدخل عنوان IP يدويًا.
- «يجب أن يعمل الجهازان بإصدار zakdroid-code نفسه»: حدّث التطبيق الأقدم.
- «رمز خاطئ» أو «انتهت صلاحية الرمز»: اكتب الرمز الظاهر الآن على المُشغِّل.
- «هوية المُشغِّل غير مطابقة»: امسح رمز QR مرة أخرى. إذا تكرر ذلك، فقد يكون جهاز آخر ينتحل صفة المُشغِّل.

### الأمان باختصار

- كل البيانات مشفرة بـ TLS 1.3، ولكل جهاز مفتاح خاص محفوظ في مخزن مفاتيح Android لا يغادره.
- رمز الاقتران صالح لمرة واحدة ولمدة دقيقتين، ويتغير بعد 3 محاولات خاطئة.
- يرى المُشغِّل كل ما يطبعه البرنامج ويستطيع مستخدمه الكتابة فيه، فلا تقرن إلا الأجهزة التي تملكها.

</div>
