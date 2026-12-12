# Midori Android Native Engine

The JNI adapter uses the `brave/adblock-rust` 0.13.7 crate published from revision
`fe960fbf5485b9f266e5a7f64973aadbd430c60c`. Its version and checksum are pinned in `Cargo.lock`.
The Rust library is independent of Chromium. GeckoView implements its decisions
via Midori’s internal extension.

Python 3, Rust 1.98.0, and Android NDK 29.0.14206865 are required. Setup:

```sh
rustup toolchain install 1.98.0 --profile minimal
rustup target add --toolchain 1.98.0 aarch64-linux-android armv7-linux-androideabi x86_64-linux-android i686-linux-android
```

Gradle automatically compiles and packages the library for the project's ABIs.
Using `-PfullAbiBuild=true` also includes x86. The Linux library for JVM tests
is built using `buildHostAdblock`. The Android build maintains 16 KiB alignment.
No external precompiled libraries are included in the repository.

```sh
cargo +1.98.0 test --locked --manifest-path native/adblock/Cargo.toml
./gradlew :app:generateBundledFilters
./gradlew :app:testOriginalPlaystoreDebugUnitTest --tests 'org.midorinext.android.adblock.*'
python3 scripts/vendor-adblock-licenses.py
```

Filter lists are preprocessed for Gecko’s capabilities and aggregated before
compiling two engines: one for trackers and one for full protection. The engine
handles its own domain and private suffix resolution. Explicit `$document` exceptions are also compiled separately, ensuring that an exception triggered by a script does not escalate into an exception for the entire page (including its frames).

JNI identifiers are stored in a registry synchronized with `Arc` references; unvalidated pointers are never converted into integers. When engine instances are replaced, concurrent queries are preserved, and the previous engine instances are released. JNI errors are converted into Java exceptions, and the bridge ensures that the page remains loaded even if a query fails.

Serialization combines the two `adblock-rust` representations, using a validated 64-bit length field. Caches are identified based on the engine revision, adapter version, preprocessed lists, and included resources. Binary backups for the APK are generated using the same adapter and verified within GeckoView.

Scriptlets continue to utilize the established catalogs from uBlock and AdGuard. Rust handles network-related tasks and selectors; it does not execute code retrieved from subscriptions. Licensing information for the engine and its dependencies can be found in `app/src/main/assets/adblock/rust-licenses`.

The integrated "Bypass Paywalls Clean" list shares its source and backend with the desktop version. The [paywall analysis and integration documentation](../../../src/browser/components/blocker/PAYWALLS.md) details its activation, scope, and validation. Its representations are regenerated via the `:app:generateBundledFilters` task, alongside other bundled sources.

The internal extension (version 2.8) applies supported hiding and styling actions using user CSS—including content added after the initial page load. These rules avoid the need for JavaScript DOM traversal and do not require a procedural observer. The CSS is limited to 65,536 characters; more complex actions continue to be handled by the existing execution mechanism. The `NativeCosmeticsDeviceTest` and `CosmeticRetentionDeviceTest` tests
verify new content, exceptions, the removal of styles, and retention during
normal and private browsing. `scripts/tests/cosmetic-native-styles.cjs` allows
for comparing the current script against a previous version using Playwright;
its synthetic timing data does not represent the full load of real-world websites.
