# Lectern

An Android app for [Audiobookshelf](https://www.audiobookshelf.org/) where you
read and listen at the same time: the ebook highlights each sentence while the
audiobook plays, and the page turns with the narrator.

<p>
  <img src="screenshots/lectern/reader.png" width="200" alt="The reader highlights the sentence being narrated, with a slim player bar below">
  <img src="screenshots/lectern/reader-menu.png" width="200" alt="The full bars: contents, reader settings and the chapter slider">
  <img src="screenshots/lectern/recap.png" width="200" alt="A spoiler-free recap of the book so far">
  <img src="screenshots/lectern/home.png" width="200" alt="The home screen with two shelves of books">
</p>

*The screenshots show public-domain books with home-made covers. The recap text
is an example.*

Lectern is a fork of the
[Audiobookshelf app](https://github.com/advplyr/audiobookshelf-app) and keeps
what that app does, from streaming and downloads to Android Auto. It adds:

- **Read-along.** The sentence you hear is highlighted, also offline once the
  book is downloaded.
- **A reader made for it.** See the audio time of the page you are on, turn
  pages without opening a menu, and jump back to where the audio was.
- **An optional AI companion.** A recap of the story so far, an X-Ray of
  people and places, and answers to your questions, based only on the text
  before your position. It uses an AI provider you choose, or a model on your
  own hardware. It is off until you set it up.

This is a hobby project and an early version. It is not made or supported by
the Audiobookshelf team, so please don't report Lectern's problems to them.

## Install

You need an Android phone (Android 7 or newer) and your own
[Audiobookshelf server](https://www.audiobookshelf.org/), version 2.26 or
newer. There is no iOS version.

1. On your phone, open the
   [latest release](https://github.com/giejay/lectern-app/releases/latest) and
   download the `lectern-….apk` file.
2. Open the downloaded file. The first time, Android asks whether your browser
   may install apps: allow it, go back, and tap **Install**.
3. Open Lectern and log in to your Audiobookshelf server as usual.

Lectern installs next to the official Audiobookshelf app, so you can try it
without losing anything. Downloaded books are not shared between the two.

To update, install a newer APK over the old one. You keep your login and
downloads.

If you log in with SSO (OpenID Connect) and have both apps installed, Android
may ask which one to open after signing in. Choose Lectern.

## Set up read-along

Lectern already works as a normal Audiobookshelf app. For read-along and the AI
companion you also run
**[lectern-server](https://github.com/giejay/lectern-server)**, a Docker
container next to Audiobookshelf that matches each ebook to its audiobook.

1. Follow the
   [lectern-server install guide](https://github.com/giejay/lectern-server#install-step-by-step).
2. In the app, open the menu, **Settings**, and scroll to **Lectern**. Enter the
   server's address, for example `http://192.168.1.10:8090`, and tap
   **Save and test**.
3. Open a book that has both an EPUB and audio. If its read-along isn't there
   yet, tap **⋮** and choose **Create read-along**.
4. When it's ready, tap **Read**, then play.

## Using the reader

| Do this | To |
| --- | --- |
| Tap the right side, or swipe left | Go to the next page |
| Tap the left third, or swipe right | Go back a page |
| Tap the top, or the bottom quarter | Open the full bars: contents, settings and the chapter slider |
| Tap the page while the bars are open | Close them. The page doesn't turn |
| Tap the full-screen button in the slim bar | Hide the player and keep one line with the time |
| Press and hold a sentence | Play from there, copy it or highlight it |

Turning a page yourself pauses the audio and moves it to the first sentence of
that page. The yellow button takes you back to where you were listening.

## Build it yourself

You need Node.js 20, Java 21 and the Android SDK.

```sh
npm ci
npm run generate
npx cap sync android
./android/gradlew assembleDebug -p android
```

The APK ends up in `android/app/build/outputs/apk/debug/`. After changing the
web part, run `npm run generate` and `npx cap sync android` again. The app is
built with [NuxtJS](https://nuxtjs.org/) and
[Capacitor](https://capacitorjs.com/).

GitHub also builds an APK for every push, under
[Actions](https://github.com/giejay/lectern-app/actions/workflows/build-apk.yml).
Those are test builds. To make a release, set the same version in
`package.json` and `android/app/build.gradle`, and push a tag such as `v0.1.0`:
it creates a draft release with the APK.

## Credits and license

- [Audiobookshelf](https://github.com/advplyr/audiobookshelf-app) by advplyr and
  contributors, the app this is built on
- [Storyteller](https://storyteller-platform.gitlab.io/storyteller/), whose aligner matches the text to the audio

Licensed under the [GPL-3.0](LICENSE), like the original.
