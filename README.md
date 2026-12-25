# TimaMobileAssistant

A small Android assistant that sends messages and makes calls. Hold the side button, then say
what you want. What you say appears letter by letter as you speak. It works over any app and on the lock screen.

- "napisz do Tomka że się spóźnię" sends `spoznie sie` to Tomek
- "spytaj Basię czy przyjdzie" sends `przyjdziesz?` to Basia
- "napisz do niego na instagramie siema" writes to the last person, on Instagram
- "zadzwoń do Tomka" or "call Tomek" starts a call in the app you chat with them on: Messenger, Instagram or Telegram

Messages go through the [Beeper](https://www.beeper.com) app on the same phone. There is no server.

## Install

You need Android 15 or newer and Beeper, signed in.

1. Download the APK from [the latest release](https://github.com/ttttima/TimaMobileAssistant/releases/latest) and open it.
2. Open TimaMobileAssistant and follow **Finish setup**.
3. On a Samsung phone, search the settings for "Side button" and set press and hold to the digital assistant.
4. Optional: add people under **People**, and a Claude API key.

If holding the button does nothing on a Samsung phone, look in Good Lock and in Modes and Routines for a
routine that uses the side button. Such a routine gets the press before any assistant does.

Later versions are offered inside the app, under **Updates**.

## How it behaves

- **Countdown.** You see the person, the app and the exact text, and have 2 seconds to cancel or edit. The time can be changed.
- **Never a guess.** If it isn't clear who you mean, nothing is sent and you pick the chat once. The choice is remembered.
  Several chats with the same name: the newest wins only when it is clearly newer.
- **Never twice.** Each confirmation sends once. A failed message is not repeated.
- **Polish name endings** work by themselves: Tomek, Tomka, Tomkowi, Tomkiem.
- **One message style.** Always Polish, lowercase, without commas, full stops or Polish letters. It is set in `MessageStyle` in `Rules.kt`.
- **Locked phone.** Saved people can be messaged without unlocking, so anyone holding the phone can do that too.
  New people, chat lists and calls need unlocking.
- **"Sent through Beeper"** means that Beeper accepted the message. Beeper doesn't report delivery to other apps.
- **Test and Real.** Settings has a switch. Test does everything, opens the chat and finds the call button, but sends nothing and presses nothing. It starts on Test.
- **Calls** happen in Messenger, Instagram or Telegram, never as phone calls. None of these apps lets other apps start a call, so the app opens the chat, checks the name at the top and presses the call button. That needs the app turned on under Accessibility. Instagram also needs the person's username, entered under People.

## Speech

With a free [Groq](https://console.groq.com) key in Settings, Whisper (large-v3-turbo) writes down what you say. It is
far better at Polish than the phone, but your voice is sent to Groq and the text appears about a second after you stop
talking. Without a key the phone's own speech service is used. The free tier allows roughly 2,000 commands a day.

## AI

Simple Polish commands are handled on the phone. English messages and harder sentences need your own
[Claude API key](https://platform.claude.com), entered in the app. The text of such a command is then sent to
Anthropic (Claude Haiku 5.5). Without a key the app says so.

## Privacy

People and chat links stay on the phone and are excluded from backups. The API key is encrypted with the
Android Keystore. Speech is handled by the speech service chosen in the settings, normally Google's.
Message texts and names are never logged.

## Build

You need the Android SDK and JDK 17 or newer.

```bash
./gradlew testDebugUnitTest assembleDebug
```

Debug builds always stay in Test mode.

To publish a version, put the signing key's details in the git-ignored `keystore.properties`
(`scripts/make-signing-key.sh` makes one), push, and run:

```bash
bash scripts/release.sh v1.2.3 notes.md
```

| File | What it does |
|---|---|
| `AssistServices.kt`, `AssistActivity.kt` | Being the assistant, and the screen over other apps |
| `Assistant.kt` | The flow from words to a sent message or a call |
| `Rules.kt` | Commands, name endings, choosing a chat, message style |
| `Claude.kt` | The AI for what the rules can't settle |
| `Beeper.kt`, `Calls.kt`, `Speech.kt` | Messages, calls in the chat apps, speech |
| `Transcript.kt` | The words appearing while you speak |
| `Star.kt`, `Frost.kt`, `Aura.kt`, `Theme.kt` | Looks |
| `SettingsActivity.kt`, `Prefs.kt` | Settings and storage |
| `update/` | In-app updates from GitHub releases |
