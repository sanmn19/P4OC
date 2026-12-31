# Voice mode: controlling OpenCode by voice

Hands-free control surface of the app: a Home-level mode for finding and switching chats, and a
per-chat mode for talking to the agent. Read this file when a task involves voice mode, wake words,
dictation routing, or making an agent aware that it is being addressed by voice.

## Commands the user can say

| Spoken | Effect |
|--------|--------|
| `opencode <question>` | Asks in a **side conversation**, forked from the open chat. The open chat's context is not extended. |
| `opencode main thread <question>` | Sends the question **into the open chat**; the answer is recorded there. |
| `opencode clear` / `opencode reset` | Drops the side conversation and starts a fresh one. |
| `opencode build mode` / `opencode plan mode` | Switches the agent without adding to the conversation. |
| `opencode change model <name>` | Picks a model from any connected provider. |
| `opencode effort low\|medium\|high\|off` | Sets the model's reasoning effort. |

## Routing rules

- The wake word may appear **anywhere** in an utterance; everything before it is treated as
  background chatter and dropped. The **last** wake word wins.
- Recognition spellings are matched with a small edit budget, so `opencode`, `open code`,
  `open-code`, `opten code`, `often code`, `open coat` and `and code` all wake it, optionally
  preceded by `hey` / `ok` / `okay`. Ordinary phrases such as "open the file" or "code review" do
  not.
- A bare wake word followed by a pause makes the **next** utterance the request.
- `main thread` must follow the wake word; anything else is a side-conversation request.
- Utterances without the wake word are never sent. The wake matcher lives in
`core/voice/WakeWordMatcher.kt` and is shared by the Home and per-chat parsers.

## Home voice mode (whole app)

The microphone icon in Home's header starts app-wide voice mode. It finds chats and switches
between them, then hands the microphone to the chat it opens.

| Spoken | Effect |
|--------|--------|
| `opencode find chats <words>` | Matches session titles and project directories; reads up to 5 results. |
| `opencode open <number or title>` | Asks "Open <chat> in <project>?" and waits for confirmation. |
| `opencode switch to <number or title>` | Same as open: switches the active chat after confirmation. |
| `opencode fork <number or title>` | Asks "Fork <chat>?"; the fork opens in its own tab. |
| `yes` / `confirm` / `do it` | Confirms the pending open or fork (no wake word needed). |
| `no` / `cancel` | Drops the pending action. |

Chats are matched on loaded workspace owners; `open` routes to the session's own server and
workspace, never the active tab. After opening a chat, [VoiceModeHandoff] asks that chat to start
its own voice mode, so the conversation continues hands-free.

### Recognition limits

The streaming models run on the phone. Sherpa's small Zipformer is fast and lightweight; Moonshine
Medium is much larger but more accurate. In real-audio tests, clean speech, 20 dB signal-to-noise,
and recordings attenuated by 30 dB were recognised; 10 dB-SNR clips still occasionally lost the
wake word. If a request is missed in a very noisy room, repeat it or move closer.

## Engines

| Engine | Where it runs | Voice mode | Notes |
|--------|---------------|-----------|-------|
| Sherpa-onnx streaming Zipformer | on-device, 70 MB | yes | default streaming engine, lowest CPU |
| Moonshine Medium streaming | on-device, 269 MB | yes | best accuracy in the benchmark, download in Settings → Voice |
| Whisper (tiny/base/small) | on-device, whisper.cpp | dictation only | not streaming; used by the composer mic |

Moonshine is the official `ai.moonshine:moonshine-voice` Android library. Its model downloads to
`noBackupFilesDir/moonshine-models` and can be deleted from Settings. The vendored AAR is repackaged
with a renamed ONNX Runtime so it can coexist with sherpa-onnx (see `app/libs/README.md`).

## Behaviour in the app

- Green banner, "Listening — say "opencode …"" — waiting for the wake word.
- The selected streaming engine (Sherpa or Moonshine) supplies both the transcript and the
  per-utterance audio used by voice isolation.
- Red banner, "Recording…" — from the wake word until the request has been sent.
- Replies are **spoken as a summary** (markdown, code and URLs removed, first ~3 sentences), not
  verbatim; the full text stays in the chat.
- The side chat is a temporary fork: hidden from session lists and deleted when voice mode ends.
- Voice isolation (optional, Settings → Voice): utterances whose speaker embedding does not match
  the enrolled profile are ignored before routing. The gate has a tolerance band so borderline
  matches are kept.
- Sending a message ends any active composer dictation and discards its transcript, so the next
  voice-button press starts a fresh draft. While dictating into a field that has grown past its
  visible height, the composer scrolls to keep the newest words in view.

## Where it lives

| Concern | File |
|---------|------|
| Wake word and routing | `app/src/main/java/dev/blazelight/p4oc/core/voice/VoiceCommand.kt` |
| Loop: listen → route → speak | `core/voice/VoiceModeController.kt` |
| Spoken summaries | `core/voice/SpeechSummary.kt` |
| Streaming recognition (Sherpa) | `core/voice/SherpaVoiceController.kt`, `SherpaStreamingRecognizer.kt` |
| Streaming recognition (Moonshine) | `core/voice/MoonshineVoiceController.kt`, `MoonshineModelStore.kt` |
| Utterance end detection | `core/voice/UtteranceSilence.kt` |
| Speaker isolation | `core/voice/SpeakerEmbedder.kt`, `VoiceEnroller.kt` |
| Banner UI | `ui/screens/chat/VoiceModeHeader.kt` |
| Home voice mode | `ui/tabs/MainTabScreen.kt` (`globalVoiceHost`), `core/voice/GlobalVoiceController.kt`, `core/voice/GlobalVoiceCommand.kt` |
| Chat hand-off | `core/voice/VoiceModeHandoff.kt` |
| Earcons | `core/voice/VoiceCue.kt` |
| User-facing command list | `res/values/strings.xml` (`voice_commands_*`), Settings → Help |

## When responding to a voice request

Treat the text as dictated speech: it may contain recognition errors, missing punctuation and
filler words. Answer in short, speakable sentences first, and keep detail for the chat.
