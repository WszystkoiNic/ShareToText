<div align="center">

<img src="fastlane/metadata/android/en-US/images/icon.png" width="140" alt="ShareToText icon: three lines of text inside a colorful scanner frame">

# ShareToText

**Share. Get the Text. Made to feel native.**

Every phone should have OCR, whatever its price. <br>
No app to open, no internet, not a single permission.

[![License: GPL-3.0-or-later](https://img.shields.io/badge/license-GPL--3.0--or--later-8A57FE?style=for-the-badge)](LICENSE)
![Android 12+](https://img.shields.io/badge/Android-12+-2F9C82?style=for-the-badge&logo=android&logoColor=white)
![Permissions: none](https://img.shields.io/badge/permissions-none-FF4F92?style=for-the-badge)
![Works offline](https://img.shields.io/badge/works-offline-FDC23E?style=for-the-badge)

<br>

<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.jpg" width="30%" alt="A photo of a menu with all of its text highlighted">
&nbsp;
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.jpg" width="30%" alt="One dish selected directly on the photo, with a Copy button next to it">
&nbsp;
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.jpg" width="30%" alt="All of the text in a sheet over the photo">

</div>

## Not another app to open

You are looking at a photo. You tap **Share**. You have the text.

ShareToText is made to feel like something your phone could always do. It has no icon in the app drawer, no home screen
and nothing to set up. It waits in the Share menu, shows up when you share an image, and is gone when you close it.

## How to use it

1. Open a photo or a screenshot in any app and tap **Share**.
2. Pick **ShareToText**. The photo fills the screen and its text lights up.
3. Hold a word, pull the handles to select exactly what you need, down to a single letter, then tap **Copy**. Or copy
   everything with the big button.

## Why you may like it

- **Text stays where it is.** Select it directly on the photo, also when the photo is tilted.
- **Private by design.** Everything happens on the phone. Images and text are never saved, logged or sent.
- **Quick.** Text lights up in about half a second and is ready to copy in about one (measured on a Nothing Phone (3)).
- **Small.** About 10 MB, with the recognition models included.
- **At home on your phone.** Material 3 Expressive, in the colors of your wallpaper.
- **Really free.** Open source from top to bottom. No Google Play Services, no ads, no tracking.

## You don't have to trust me

An Android app without the internet permission cannot open a connection, the system does not let it. Check it yourself in
the [manifest](app/src/main/AndroidManifest.xml) or on a finished APK:

```sh
aapt2 dump permissions app-release.apk
```

It prints the name of the app and not a single permission.

## What it can and can't read

It is made for **printed text in the Latin alphabet**: screenshots, documents, signs, menus, labels. It is tested with
Polish and English, including `ą ć ę ł ń ó ś ź ż`. Very long screenshots work too.

On my own test images it gets about 1 character in 100 wrong on screenshots, and about 8 in 100 on difficult photos
(curved, blurry or far away). Handwriting and other alphabets are not supported.

## Get it

Download the APK from [Releases](https://github.com/WszystkoiNic/ShareToText/releases), or build the app yourself.

You need a phone with Android 12 or newer and a 64-bit ARM processor, which is nearly every phone from recent years.

<details>
<summary><b>Build from source</b></summary>

<br>

Requirements: JDK 21 and the Android SDK with platform 37.2, NDK 28.2.13676358 and CMake 3.31.6.

```sh
git clone --recurse-submodules --shallow-submodules https://github.com/WszystkoiNic/ShareToText.git
cd ShareToText
echo "sdk.dir=$HOME/Android/Sdk" > local.properties
./gradlew :app:installDebug
```

Tests and lint: `./gradlew :app:testDebugUnitTest :app:lintDebug`

For an emulator add `-Pabi=x86_64`.

</details>

## Under the hood

| Part | What it does | License |
|---|---|---|
| [PP-OCRv6 small](https://github.com/PaddlePaddle/PaddleOCR) | Models that find and read the text | Apache-2.0 |
| [ncnn](https://github.com/Tencent/ncnn) | Runs the models, built from source | BSD-3-Clause |
| [LLVM OpenMP](https://openmp.llvm.org) | Spreads that work over the processor cores, comes with the Android NDK | Apache-2.0 with LLVM exception |
| [Jetpack Compose](https://developer.android.com/compose) and Material 3 | Everything you see | Apache-2.0 |
| [Material Symbols](https://github.com/google/material-design-icons) | Icons on the buttons | Apache-2.0 |

The models are trimmed to the Latin alphabet to keep the app small. [How they were made](tools/models/README.md), with
a script that recreates them byte for byte.

## Why I made this

There is text in a photo, and you cannot copy it. On an iPhone you can. On Android it depends on which phone you have, and
that annoyed me. A year ago I made a first version with Google's ML Kit: it took 50 MB and showed the text in a popup,
without the layout of the photo. I never released it. ShareToText is the proper one.

It should be there for everybody, on nearly every phone: free, light, safe, and feeling like a part of the system.

## About me

Hi, I'm WiN. I have been poking around in phones and computers pretty much since I was born, opening every menu and trying
every option. I never had the good hardware. My main laptop came with a 2nd generation Core i3; it is about 15 years old,
and I still have it, with a better processor, a new network card and a PTM thermal pad. When your devices are always the
slow ones, you learn to get everything out of them. So I optimize things until they fly, because not only the newest
hardware should run well.

I have been on Linux since 2019, first Mint, now CachyOS. I set up my first Raspberry Pi about 8 years ago, and today I
host my own cloud and DNS at home. My first public project was [OptiGreat](https://github.com/WszystkoiNic/OptiGreat)
(2021), a Windows optimizer that I wrote by hand in Batch. If I use something, I have to know how it works.

**Why free and open source?** Because too much ends up closed and behind a paywall, and we only get further when we share
what we know. I had this problem, so I made a solution. Charging others for it would not feel right. If it is worth
something to you and you [donate](https://github.com/sponsors/WszystkoiNic), I am really grateful, and it keeps me going.

**How it is made:** Claude Code writes the code. The ideas, the design, the decisions and the testing are mine.

## License

ShareToText is free software under the [GNU General Public License](LICENSE), version 3 or any later version.
