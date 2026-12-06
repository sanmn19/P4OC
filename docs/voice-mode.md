# Voice mode: controlling OpenCode by voice

Hands-free control surface of the app. Read this file when a task involves voice mode, wake words,
dictation routing, or making an agent aware that it is being addressed by voice.

## Commands the user can say

| Spoken | Effect |
|--------|--------|
| `opencode <question>` | Asks in a **side conversation**, forked from the open chat. The open chat's context is not extended. |
| `opencode main thread <question>` | Sends the question **into the open chat**; the answer is recorded there. |
| `opencode clear` / `opencode reset` | Drops the side conversation and starts a fresh one. |

## Routing rules

- The wake word may appear **anywhere** in an utterance; everything before it is treated as
  background chatter and dropped. The **last** wake word wins.
- Recognised spellings: `opencode`, `open code`, `open-code`, `opencodes`, `opencoded`, optionally
  preceded by `hey` / `ok` / `okay`.
- A bare wake word followed by a pause makes the **next** utterance the request.
- `main thread` must follow the wake word; anything else is a side-conversation request.
- Utterances without the wake word are never sent.

## Behaviour in the app

- Green banner, "Listening — say "opencode …"" — waiting for the wake word.
- Red banner, "Recording…" — from the wake word until the request has been sent.
- Replies are **spoken as a summary** (markdown, code and URLs removed, first ~3 sentences), not
  verbatim; the full text stays in the chat.
- The side chat is a temporary fork: hidden from session lists and deleted when voice mode ends.
- Voice isolation (optional, Settings → Voice): utterances whose speaker embedding does not match
  the enrolled profile are ignored before routing. The gate has a tolerance band so borderline
  matches are kept.

## Where it lives

| Concern | File |
|---------|------|
| Wake word and routing | `app/src/main/java/dev/blazelight/p4oc/core/voice/VoiceCommand.kt` |
| Loop: listen → route → speak | `core/voice/VoiceModeController.kt` |
| Spoken summaries | `core/voice/SpeechSummary.kt` |
| Streaming recognition | `core/voice/SherpaVoiceController.kt`, `SherpaStreamingRecognizer.kt` |
| Utterance end detection | `core/voice/UtteranceSilence.kt` |
| Speaker isolation | `core/voice/SpeakerEmbedder.kt`, `VoiceEnroller.kt` |
| Banner UI | `ui/screens/chat/VoiceModeHeader.kt` |
| User-facing command list | `res/values/strings.xml` (`voice_commands_*`), Settings → Help |

## When responding to a voice request

Treat the text as dictated speech: it may contain recognition errors, missing punctuation and
filler words. Answer in short, speakable sentences first, and keep detail for the chat.
