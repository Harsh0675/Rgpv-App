# RGPV Results

An unofficial Android app for viewing RGPV B.E. / B.Tech semester results, built with Kotlin and Jetpack Compose.

> This app is not affiliated with or endorsed by RGPV. Always verify results on the [official portal](https://result.rgpv.ac.in/result/BErslt.aspx).

## Features

- Fetch a result by enrollment number and semester, or paste the result page's HTML
- SGPA / CGPA calculator
- Saved history on the device
- Notices read from the RGPV home page (empty when the site cannot be reached)
- Shareable text summary
- Voice reading of a result, and optional celebration music (Gemini features need an API key)

## When a result cannot be fetched

The portal may be unreachable or require a CAPTCHA. The app then shows an error. It never generates or guesses marks.

## Build

Open the project in Android Studio, or run `gradle assembleDebug` with JDK 17. The [Build RGPV APK](.github/workflows/build-apk.yml) workflow builds a debug APK on every push to `main`.

For the optional Gemini features, copy `.env.example` to `.env` and set `GEMINI_API_KEY`. Do not share an APK built with your own key.
