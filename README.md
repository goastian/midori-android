<p align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.webp" alt="" width="80" height="80">
</p>

<h1 align="center">Midori for Android</h1>

<p align="center">
  A free, open-source browser for Android 8.0 and later, built on Mozilla's GeckoView.
</p>

<p align="center">
  <a href="https://play.google.com/store/apps/details?id=org.midorinext.android">Google Play</a> ·
  <a href="https://github.com/goastian/midori-android/releases">APKs and release notes</a> ·
  <a href="https://astian.org/midori-browser/android/">Official website</a>
</p>

<p align="center">
  <img src="https://astian.org/themes/astian/assets/images/official/android-overview.webp" alt="Midori for Android showing home screen shortcuts and the browser menu" width="460">
</p>

## Browsing with Midori

- Use private tabs and the built-in ad and tracker blocker. You can change the
  blocking level, add filter lists or make an exception for a site.
- Group related tabs or switch between grid, list and carousel views. On `main`,
  turn on **Show tab bar** in **Customize** to find **Compact tabs and address bar**.
- Add shortcuts to Midori's home page, install web apps and manage compatible
  extensions. Pick a dark theme or follow your system setting.
- Use the browser menu to share a page, save it as a PDF or find your bookmarks,
  history and downloads. You can also open MidoriVPN from the menu to choose a
  location for your browser traffic.

## Midori Sync

Open **Login** in the browser menu. Sign in with your Astian account, or choose
**Connect Android** in the [Midori Sync portal](https://sync.astian.org/) on your
computer and scan the QR code with Midori. Use your MS2 recovery code to unlock
existing data. For a new account, save the recovery code when you set up encryption.

Choose which data to sync with Midori Desktop. Android supports bookmarks,
history, passwords, payment cards, addresses and saved form values. You can review
conflicting changes in Sync settings. Disconnecting leaves your local browsing data
on the device.

## Build from source

The native build scripts use the Linux x86-64 NDK toolchain. Set up JDK 17, Python 3
and `rustup`. In Android Studio's SDK Manager, install Android SDK Platform 37 and
NDK `29.0.14206865`. Run these commands from the project root.

```sh
rustup toolchain install 1.98.0
rustup target add --toolchain 1.98.0 aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
./gradlew :app:assembleOriginalPlaystoreDebug
```

Look for APKs under `app/build/outputs/apk/originalPlaystore/debug/`. The debug app
uses `org.midorinext.android.debug`, so it can sit alongside the release app.
Gradle normally increments `version.properties` on builds. Pass
`-Pplaystore_version_code` with an explicit value to keep the file unchanged.

### Device tests

Build the debug app and its instrumentation test APK together.

```sh
./gradlew :app:assembleOriginalPlaystoreDebug \
  :app:assembleOriginalPlaystoreDebugAndroidTest \
  -Pplaystore_version_code=2026000200
```

Use synthetic accounts for device tests and preserve any existing debug profile.
Get the project owner's approval before adding a build type or product flavor.

### Release signing

Debug builds use the debug key. For a release, copy
[keystore.properties.example](keystore.properties.example) to `keystore.properties`
in the project root, run `chmod 600 keystore.properties`, and fill in the keystore
password, key alias and key password. Gradle reads the UTF-8 file automatically,
including in Android Studio. The path defaults to `upload-keystore.jks` in the
project root. Use an absolute path if you keep the keystore elsewhere. In Java
properties syntax, escape a literal backslash as `\\`.

| Environment variable | Gradle user property |
| --- | --- |
| `KEYSTORE_PLAYSTORE_PASSWORD` | `keystore_playstore_password` |
| `KEYSTORE_PLAYSTORE_ALIAS` | `keystore_playstore_alias` |
| `KEYSTORE_PLAYSTORE_KEY_PASSWORD` | `keystore_playstore_key_password` |
| `KEYSTORE_PLAYSTORE_PATH` (optional) | `keystore_playstore_path` |

Set Gradle user properties in `~/.gradle/gradle.properties`. Gradle checks project
properties first, then environment variables, then `keystore.properties`. Release
validation checks for a keystore and nonblank credentials before building APKs or app
bundles. Keep signing files and credentials out of Git. In CI, store the keystore
as a protected file and the passwords as masked, protected variables.

### Bundled MidoriVPN

Android bundles the stable Firefox release of MidoriVPN with Android-specific
changes. Compare the checked-in files with the latest stable release from the
project root.

```sh
bash scripts/sync-midori-addons.sh --check midori-vpn
```

Omit `--check` to import the latest stable release. The
[GitHub Actions workflow](.github/workflows/verify-midori-vpn.yml) runs the same
comparison daily, on relevant pull requests and on manual dispatch.

### Midori Sync core

Android packages the native encryption and merge code from the Desktop SDK with
a hash manifest. If you have the combined development checkout, run this from the
Android project root to verify the copy.

```sh
python3 scripts/vendor-sync-core.py --check
```

## Community

If you hit a bug, share your Midori version, Android version, device model and the
steps to reproduce it. [GitHub Issues](https://github.com/goastian/midori-android/issues)

Follow the project on [Telegram](https://t.me/midoriweb) or [X](https://twitter.com/grupoastian).
You can also see the project's [star history](https://www.star-history.com/#goastian/midori-android&Date).

## Sponsors

<div align="left">
  <a href="https://www.herodevs.com/">
    <img src="https://cdn.prod.website-files.com/62865614b39c464b76d339aa/668c0ec8bc50d24d58a40475_Logo%20Gradient%20Darkmode.svg" alt="HeroDevs Logo" width="400" height="200">
  </a>
</div>

[ADS.FUND](https://ads.fund/token/0xadff14b59f07c283470dbd50695b0df84e30471a) also supports
Midori for Android. You can donate through [Stripe](https://donate.stripe.com/00g6s675Xawl6ZO9AH),
[Patreon](https://www.patreon.com/midori_browser) or [Ko-fi](https://ko-fi.com/T5V5269OIA).

## License

Midori for Android is released under the [Mozilla Public License 2.0](LICENSE).
