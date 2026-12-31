# Building RIPley from source

Official releases are signed by the maintainer with the RIPley release key. Its certificate SHA-256 is `ef663a9d32cfba3711d0bfe97fefbf4e64b98b720acb1bdae196688a94856be6`. Builds from this page are unsigned or debug-signed and cannot update an official install.

This builds an unsigned release APK and a debug APK from a clean clone. The versions below are read from the build files; if they disagree with this page, the build files win.

## What you need

| Tool | Version | Set in |
|---|---|---|
| JDK | 25 | `app/build.gradle.kts` (`jvmToolchain(25)`) |
| Gradle | 9.9.3, through the wrapper | `gradle/wrapper/gradle-wrapper.properties` |
| Android Gradle Plugin | 9.5.3 | `gradle/libs.versions.toml` |
| Kotlin | 2.4.21 | `gradle/libs.versions.toml` |
| Android SDK platform | API 37, minor level 1 (`platforms;android-37.1`) | `app/build.gradle.kts` (`compileSdk`) |
| Android NDK | 30.0.16248370 | `app/build.gradle.kts` (`ndkVersion`) |
| CMake | 4.1.2 (SDK package `cmake;4.1.2`) | `app/build.gradle.kts` |
| Git | any recent version | used by CMake to fetch RIPlib |

Install the SDK pieces with `sdkmanager`:

    sdkmanager "platforms;android-37.1" "ndk;30.0.16248370" "cmake;4.1.2" "platform-tools"

Point Gradle at the SDK, either with `ANDROID_HOME` or a `local.properties` file in the repository root (it is git-ignored):

    sdk.dir=/path/to/Android/sdk

Run Gradle with JDK 25 as `JAVA_HOME`. Older JDKs have failed with this Gradle version.

## Network access on the first build

The first build downloads three things:

1. **Gradle itself.** The wrapper checks the download against the SHA-256 in `gradle/wrapper/gradle-wrapper.properties` (`distributionSha256Sum`).
2. **Maven dependencies** from Google Maven and Maven Central. Every artifact is checked against the SHA-256 recorded in `gradle/verification-metadata.xml`. A dependency that is missing from that file, or whose checksum differs, fails the build.
3. **RIPlib**, the C RIPscrip renderer, cloned from `https://github.com/BradHawthorne/riplib.git` by CMake at configure time. It is pinned to commit `cc1186c9b012e56566a1f1b8d3ff788a85821ee8` in `app/src/main/cpp/CMakeLists.txt`. At every configure, `app/src/main/cpp/patches/` removes RIPlib's historical font, icon and table data and substitutes the freely licensed stand-ins from `app/src/main/cpp/standin/`. The step fails if the expected markers are missing.

### What the dependency check proves

- **Every artifact** must match its recorded SHA-256.
- **Artifacts signed with a key we confirmed with its publisher** must also carry a good signature. These are Google's AndroidX and Android key and the Apache MINA key. `tools/supply-chain/trusted-keys.json` lists the fingerprints and where each was read; the public keys are in `gradle/verification-keyring.keys`. No key server is asked.
- **Artifacts signed with other keys** (Kotlin and JUnit, for example) have only the checksum. We have not confirmed those keys with their publishers, so `gradle/verification-metadata.xml` lists them under `ignored-keys`, Gradle's name for signatures that count for nothing.
- **Artifacts without a signature** have only the checksum too. `tools/supply-chain/unsigned-upstream.txt` lists them. The repository that serves them has no signature file for them.

An artifact signed with a key on neither list fails the build. That happens after some dependency updates and is the point of the check: do not add a key because the build asks for it. To update, add the new checksums to `gradle/verification-metadata.xml` and the new components to `tools/supply-chain/repo-map.json`, then run:

    python -I tools/supply-chain/survey_signatures.py --metadata gradle/verification-metadata.xml --repo-map tools/supply-chain/repo-map.json --out survey.tsv
    python -I tools/supply-chain/build_verification_metadata.py --metadata gradle/verification-metadata.xml --sigsurvey survey.tsv --spec tools/supply-chain/trusted-keys.json --out gradle/verification-metadata.xml --unsigned-list tools/supply-chain/unsigned-upstream.txt

A new key goes on the ignored list by itself. It goes in `trusted-keys.json` only after its fingerprint was read from a page or file the publisher controls. `tools/supply-chain/run-verification-experiments.sh` shows that a wrong key, a wrong checksum and an unknown key are all refused.

## Build

From the repository root:

    ./gradlew :app:assembleRelease      # unsigned release APK
    ./gradlew :app:assembleDebug        # debug APK, signed with your local debug key

Outputs:

- `app/build/outputs/apk/release/app-release-unsigned.apk`
- `app/build/outputs/apk/debug/app-debug.apk`

An unsigned APK cannot be installed. To try your own build on a phone, use the debug APK, or sign the release APK with your own key using `zipalign` and `apksigner` from the SDK build tools. Android will not install your build over an official release, or the other way round, because the signing keys differ. Uninstalling to switch removes saved BBS entries and trusted host keys.

## Tests

    ./gradlew :app:testDebugUnitTest    # JVM unit tests
    ./gradlew :app:lintDebug            # Android lint
    ./gradlew :app:connectedDebugAndroidTest   # device tests, needs an emulator or phone

The device tests run their own SSH server inside the test process, on the device's loopback address. A few tests need a local test BBS. When a required prerequisite is missing, the run must report it as could-not-run, never as a pass. Report any test that silently passes in that situation as a bug.

### The responsiveness gate

`HostileStreamFramesDeviceTest` is the test that decides on responsiveness for a release. A test board draws without pause while raw touches go in through the system, and each step is timed from the finger going down to the first frame handed to the display that shows the result. The limits are 3 seconds for a step and 2 seconds for a main-thread stall. Two more tests in the class put a late answer and a stall into the app and must see those limits broken.

`HostileStreamDeviceTest` keeps the older timing through Compose's test helpers. Its step times include the helpers' own waiting, so they are logged only.

To see a run in Perfetto, `tools/trace/device-trace.pbtxt` is the trace config and `tools/trace/find_app.py` explains the commands and checks that the app's process carries its own name in the trace.

### What CI does not test

A green CI run is not a full test pass. The `ci.yml` workflow runs the JVM unit tests, lint, the build and the host native tests. It cannot run everything:

- Two unit tests skip on GitHub because they need files that are not public. `RipMuxSplitTest#corpusStreamsInvariantUnderSplits` needs a private collection of historical RIP files, and `RipTextWindowTest#productionCaptureMainMenuShowsNoStaleText` needs a private capture of a live board. A synthetic fixture covers the same rule as the second one. A skipped test did not pass; it did not run.
- After the unit tests, `tools/ci/check_skips.py` lists the skipped tests and their reasons in the job summary. It fails the job when a test that is not in `tools/ci/expected-skips.txt` skips, when a line in that file names no existing test, or when there are no test results to read. `python3 tools/ci/check_skips.py --selftest` checks each of those cases.
- CI runs no device tests. The device suite (`connectedDebugAndroidTest`) and the local lab tests run on the maintainer's machine against emulators. The manual `extended.yml` workflow runs part of the device suite, without the lab and persistence tests, and lists those as not run.

The per-release counts for the device suites are in [COMPATIBILITY.md](../COMPATIBILITY.md) and the release notes. The full qualification record is kept privately with the release.

## Comparing your build with a release

Release APKs on GitHub are signed by the maintainer. Your build will not be byte-identical to them, and we do not claim that signed builds are reproducible.

What you can compare:

- the unsigned APK's contents (the `classes*.dex` files, native libraries, resources and assets) against the same entries in the release APK, ignoring the signature files and the APK Signing Block;
- the version name and version code (`aapt2 dump badging <apk>`).

We have not yet measured whether two clean builds of the same commit produce identical unsigned APKs. Things that can make them differ include the absolute build path, which the native build records, and packaging metadata such as timestamps. If you compare builds, a report of what differed is welcome.

## Versioning

`app/build.gradle.kts` holds four numbers (major, minor, patch, release candidate). The version code is derived from them and always increases: `MAJOR*1000000 + MINOR*10000 + PATCH*100 + N` for release candidate N, or `+ 99` for a final release. 0.9.0 is version code 90099.

### Channels and version codes

RIPley ships on two channels, GitHub Releases and Google Play, and both use the same version code sequence.

- **One build per release.** A release is one tagged, qualified commit. The GitHub APK and the Google Play bundle are built from that commit with the same version name and version code, and the release notes record their hashes and certificate fingerprints. Since 1.0.10, the GitHub APK is the universal APK that Google Play makes and signs from that bundle.
- **Codes only go up and are never reused**, even for a withdrawn release.
- **Plain numbers since 1.0.0.** Every build that testers or users get has its own MAJOR.MINOR.PATCH number (1.0.1, 1.0.2, ...), whichever track it goes to first. There are no new release candidates.
- **Release candidates** (up to 1.0.0-rc2) sit between the previous release and their own final release (0.9.2-rc1 is 90201: above 0.9.1 at 90199, below 0.9.2 at 90299). An rc may go to a Play testing track or a GitHub prerelease, but never after its final release, because Android would treat it as older.
- **Qualification builds** (`-PripleyQualVersionBump=N`, version name `-qualbumpN`) only test updates on emulators and test phones. They are never published on any channel, because their codes can collide with a later release candidate. `tools/release-check.py` rejects them: it expects the version code the formula gives without the bump.
- **Signing.** Both channels use the same app signing certificate (SHA-256 `ef663a9d32cfba3711d0bfe97fefbf4e64b98b720acb1bdae196688a94856be6`). Google Play signs its APKs with it, so an install from either channel updates in place from the other, as long as the new version code is higher. Android refuses a lower version code over a higher one, and uninstalling to switch channels deletes saved boards and trusted host keys.
