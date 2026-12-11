# Hermes for Android

Android shell for **Hermes Agent** (Nous Research): the same interface as Hermes Desktop **v1.0.0**,
because it *is* that interface — the official Webapp the Hermes gateway serves (`hermes webapp`),
hosted in a WebView, plus the native bits a WebView lacks.

Not affiliated with Nous Research. Hermes Agent is MIT-licensed; fonts are OFL (see `licenses/`).

## Install

Download `Hermes-vX.Y.Z.apk` from [Releases](https://github.com/N1LEX/hermes_android/releases) and open it
(allow installs from your browser once). Android 10+.

## Server

Hermes **1.0.0+** with the Webapp over **HTTPS** (plain HTTP disables the mic, notifications and clipboard):

```bash
hermes update
hermes config set webapp.enabled true
hermes config set webapp.public_url https://hermes.example.com   # your tunnel / reverse proxy
hermes webapp password --username you                            # sign-in gate
hermes webapp --build-only && hermes gateway restart
curl -s https://hermes.example.com/api/status   # auth_required: true, auth_providers: ["basic"]
```

Behind Cloudflare Tunnel point the hostname at `http://127.0.0.1:9120` (`webapp.port`).
Anyone who signs in acts as the Hermes owner: every agent, terminal and file on that host.

## What the shell adds

| Native | Status |
|---|---|
| Connect screen with `/api/status` probe, clear errors, WebView version check | ✅ |
| Sign-in (`/login`, cookie persisted) | ✅ |
| Attachments: picker + camera | ✅ |
| Microphone / camera permissions for dictation and voice | ✅ |
| Downloads (URL, `blob:`, `data:`) → Downloads/Hermes | ✅ |
| Back: closes dialogs/sheets (Esc), then history | ✅ |
| Edge-to-edge, IME insets, system bars follow `theme-color` | ✅ |
| Foreign links → Custom Tabs, origin allowlist for the bridge | ✅ |
| Notifications, share-to-Hermes, terminal key row, keep-alive during turns | stage 2 |

When the app is closed, notifications come through your Hermes messaging channel (e.g. Telegram).

## Build

JDK 21, Android SDK (platform `android-37.2`, build-tools 37):

```bash
./gradlew assembleDebug          # app/build/outputs/apk/debug/
./gradlew assembleRelease        # needs keystore.properties (storeFile, storePassword, keyAlias, keyPassword)
```

CI (`.github/workflows/android.yml`) builds every push; a `v*` tag builds the signed APK and publishes a release.
Secrets: `SIGNING_KEYSTORE_B64`, `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS`, `SIGNING_KEY_PASSWORD`.

See [PLAN.md](PLAN.md) for the roadmap.
