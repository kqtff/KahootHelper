# Kahoot Helper (Android)

A floating button that reads the Kahoot question on your screen, asks an AI (Groq) for the answer, and then either **highlights** it or **taps** it for you.

How it works: tap the button → the app takes a screenshot → ML Kit reads the text on the phone itself → the text goes to Groq → the answer gets a green frame (Highlight mode) or is tapped (Auto-tap mode).

> The question has to be **on your phone screen**. In a normal live Kahoot the phone only shows coloured shapes. This works for self-paced or student-paced Kahoots, and games where the host turned on showing questions on player devices.

## Screenshots

<p align="center">
  <img src="docs/screenshots/app.jpg" width="260" alt="Main screen: start button, Groq usage with requests and tokens left, answers today and all time">
  &nbsp;
  <img src="docs/screenshots/answer-stomach.jpg" width="260" alt="Japanese question about the stomach answered and auto-tapped correctly">
  &nbsp;
  <img src="docs/screenshots/answer-stem.jpg" width="260" alt="Japanese question about the plant stem answered and auto-tapped correctly">
</p>

<p align="center">
  <b>Main screen</b> with Groq usage &nbsp;·&nbsp; <b>Japanese quiz, auto-tapped</b> (食べたものを栄養に変える) &nbsp;·&nbsp; <b>Auto-tapped again</b> (くき)
</p>

## Download

Every push to `main` builds the APK in GitHub Actions:

- **Releases → "Latest build" → `KahootHelper.apk`** (easiest on a phone), or
- **Actions → latest run → Artifacts → `KahootHelper-apk`** (a zip with the APK inside).

Open the APK on your phone and allow "Install unknown apps" for your browser or file manager when Android asks.

## Setup

1. Get a free API key at <https://console.groq.com/keys> and paste it into the app.
2. Model: the default is `openai/gpt-oss-120b`. If Groq retires the model you have set, the app picks another one your key can use and saves it.
3. Pick the **quiz language**: English/Latin, Japanese, Chinese or Korean. The Japanese, Chinese and Korean options also read English.
4. Choose **Highlight** or **Auto-tap**.
5. Tap **Start floating button**:
   - Allow **Display over other apps**, then tap Start again.
   - Allow screen capture. On Android 14+ choose **Entire screen**, not a single app.
6. **Auto-tap only:** tap *Turn on auto-tap in Accessibility settings* and enable **Kahoot Helper auto-tap**.
   If Android 13+ says the setting is *restricted*: *Settings → Apps → Kahoot Helper → ⋮ → Allow restricted settings*, then try again.
7. Open Kahoot. When the question and answers are visible, tap the purple ⚡ button. Drag the button to move it. Stop it from the notification.

## Auto-detect (hands-free)

Turn on **Auto-detect questions** in Settings, or long-press the ⚡ button (it turns green). The app then reads the screen every moment. When a new question with its answer tiles appears and stays for a moment, it asks the AI by itself:

- With **Auto-tap**, it taps the answer. Fully hands-free.
- With **Highlight**, it frames the answer for you to tap.

It asks once per new question, so it uses about one Groq request per question. Long-press ⚡ again to turn it off.

## Usage card

The app's **Groq usage** card shows the limits Groq sends back with every request:

- **Requests left today**: your daily request allowance, and when it refills.
- **Tokens left this minute**: the per-minute token allowance.
- How many questions you've answered today and in total, plus the last answer.

Tap **Refresh** (or **Test key**) to send one tiny request and update the numbers. The floating answer card also shows how many requests you have left.

## Limits

- Text only: OCR can't read answers that are only pictures.
- "Select all that apply" and puzzle/type-answer questions aren't supported. The AI picks one tile.
- The AI can be wrong. Taking a moment to check the highlight is wise.
- Using this in graded or competitive games is cheating and breaks Kahoot's terms of use.

## Build locally

Android Studio, or `./gradlew assembleDebug` with JDK 17 and the Android SDK (compileSdk 34). The APK is in `app/build/outputs/apk/debug/`.

The repo includes a throwaway debug signing key (`app/debug.keystore`), so every build has the same signature and installs over the previous one.
