# Voxtape

A voice recorder for Android 10 and later, in English and Turkish. No ads; audio never leaves the phone.

- Records in the background and recovers the audio if the app is killed
- Live level meter with "too quiet" and "too loud" warnings
- Modes for notes, meetings, lectures, night and music
- Markers, folders, search, trash, playback speed

## Türkçe

Android 10 ve üzeri için Türkçe ve İngilizce ses kayıt uygulaması. Reklamsızdır, ses telefondan çıkmaz.

## Build

`gradle :app:assembleRelease`. Signing needs a local `keystore.properties` and keystore, which are not in this repository.
The app updates itself from the APK attached to the latest release (`vX.Y.Z`).
