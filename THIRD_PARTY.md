# Third-party components

RIPley's own source code is MIT licensed, Copyright (c) 2026 Tony Atkins (see [LICENSE](LICENSE)). The parts listed here come from other people and keep their own licenses. A short attribution list is in [NOTICE](NOTICE). The app shows the full license texts under About, from `app/src/main/assets/licences/`.

Each row was checked against the files themselves on 2026-12-13: the bundled file was compared byte for byte with the upstream file at the stated commit, and the license text was read from the upstream repository.

## Shipped in the app

| Component | License | Source and version | How it is used | License text |
|---|---|---|---|---|
| RIPlib, RIPscrip renderer (C) | MIT, Copyright (c) 2026 SimVU (Brad Hawthorne) | https://github.com/BradHawthorne/riplib, commit `cc1186c9b012e56566a1f1b8d3ff788a85821ee8` (tag v2.0.1) | Fetched by CMake at build time and compiled into the native library. Not stored in this repository. | `app/src/main/assets/licences/RIPLIB-MIT-LICENSE.txt` |
| Dominus 16-row CP437 font (`d16cp437.fnt`) | OFL-1.1, Copyright (C) 2020 Dimitar Toshkov Zhekov, Reserved Font Name "Terminus Font" | https://github.com/mos-8502/Dominus, commit `3000baf80ed701eac407207d2fda48369cd1af48` | Unmodified bytes, copied into the 8x16 text cell of the RIP renderer, and packaged as `assets/fonts/d16cp437.fnt` for the classic terminal font | `third_party/dominus/LICENSE-OFL-1.1.txt` (identical to upstream `copying.txt`) |
| Hershey vector fonts (nine `.jhf` files) | Hershey font use restriction (acknowledgements must travel with the data; no redistribution in the U.S. NTIS format) | https://github.com/kamalmostafa/hershey-fonts, commit `1356bf2f83d380fcef68c887e88675eb9d445d86`, folder `hershey-fonts/` | Converted at build time into BGI-format stroke data for the ten RIP stroke-font slots | `third_party/hershey/HERSHEY-NOTICE.txt` |
| Atlas 286 8x8 font, codes 00h-7Fh | MIT, Copyright (c) 2026 Tony Atkins | From the Atlas 286 project by the same author | Low half of RIPley's 8x8 font 0 (`fonts/font0/`). The high half, 80h-FFh, was drawn for RIPley. | `fonts/font0/LICENSE-ATLAS-MIT.txt` |
| Natural Earth land, 1:110m | Public domain | https://raw.githubusercontent.com/nvkelso/natural-earth-vector/v5.1.2/geojson/ne_110m_land.geojson, version 5.1.2, SHA-256 `9e0729ee253ca7d7a5c4ae9395fb1902264c5377c52e224d13dd85010e2835d9` | Drawn by `tools/world-map/make_world_map.py` into RIPley's own world map, the stand-in for the icons `WORLD-1.ICN` to `WORLD-3.ICN` | Terms: https://www.naturalearthdata.com/about/terms-of-use/, quoted in `third_party/naturalearth/README.md` |
| JSch (`com.github.mwiede:jsch` 2.28.8), with JZlib and jBCrypt | BSD-3-Clause (JSch, JZlib) and ISC (jBCrypt) | Maven Central | SSH client | `app/src/main/assets/licences/JSCH-*.txt` |
| Bouncy Castle (`org.bouncycastle:bcprov-jdk18on` 1.87) | MIT, Copyright (c) 2000-2026 The Legion of the Bouncy Castle Inc. | Maven Central | Ed25519 signature checks for SSH on Android versions below 13 | Packaged as `META-INF/LICENSE.md` in the APK |
| AndroidX, Jetpack Compose, Kotlin standard library, kotlinx.coroutines, kotlinx.serialization, atomicfu, JetBrains annotations, Okio, JSpecify, Guava listenablefuture | Apache-2.0 | Google Maven and Maven Central; versions in `gradle/libs.versions.toml` and `gradle/verification-metadata.xml` | App framework and UI | `app/src/main/assets/licences/APACHE-2.0.txt` |
| Protocol Buffers lite, repackaged in `androidx.datastore:datastore-preferences-external-protobuf` | BSD-3-Clause | Google Maven | Settings storage | Packaged in the APK under `META-INF/androidx/datastore/` |

## In the source tree only

| Component | License | Source | Notes |
|---|---|---|---|
| Dominus 8-row CP437 font (`d08cp437.fnt`) | OFL-1.1 | Same Dominus commit as above, byte-identical | Used as the reference that RIPley's own glyph checks compare against; not built into the app |
| Pixel Operator stroke fonts, converted to BGI `.CHR` by DosWorld (`third_party/dwbgi-po/`) | CC0-1.0 | https://github.com/DosWorld/dwbgi, folder `FONTS/`, byte-identical to commit `7168f3d58c582024860a267ea6267a1609ff49e6` | Not built into the current app (replaced by the Hershey data); kept for comparison. License text `third_party/dwbgi-po/PO-LICENSE-CC0.txt` is upstream `FONTS/PO.TXT` |
| Interim font 0 (`third_party/font0/`) | MIT (Atlas half) and OFL-1.1 (Dominus half) | Built from the two fonts above by `tools/font/build_font0.py` | Not built into the app; kept for reference |
| Gradle Wrapper (`gradle/wrapper/gradle-wrapper.jar`, `gradlew`, `gradlew.bat`) | Apache-2.0 | Gradle 9.9.3. The jar's SHA-256 `621008af...cdaf8` matches the checksum Gradle publishes for 9.9.3 | Build tool. The wrapper also checks the Gradle download against `distributionSha256Sum` |

## Test-only dependencies (never packaged)

JUnit Jupiter and Platform (EPL-2.0), JUnit 4 (EPL-1.0), Hamcrest (BSD-3-Clause), kotlinx-coroutines-test (Apache-2.0), AndroidX Test and Compose UI Test (Apache-2.0), and Apache MINA SSHD `sshd-netty` with Netty (Apache-2.0) and Bouncy Castle (MIT) for the local SSH test server.

## Test fixtures

The synthetic RIP test files listed in [docs/FIXTURES-CC0.md](docs/FIXTURES-CC0.md) are dedicated to the public domain under CC0 1.0 (`LICENSES/CC0-1.0-test-fixtures.txt`). That dedication covers only those files. `docs/corpus-manifest-bbsdocumentary.txt` lists the names and hashes of third-party RIPscrip files used for private comparison testing; the files themselves are not distributed.

## Historical RIPscrip material

RIPlib's upstream repository contains historical data whose redistribution rights are not established: Borland BGI stroke fonts, a CP437 bitmap font, icon bitmaps and tables taken from the TeleGrafix driver. RIPley's build removes all of it before compiling (`app/src/main/cpp/patches/riplib-provenance.cmake`) and puts the files above in its place. `tools/riplib-standin/verify_exclusions.py` checks a built APK for byte patterns of the removed data. The tables in `app/src/main/cpp/standin/ripley_derived_tables.h` are generated from mathematics and the published RIPscrip 1.54 command summary, not copied from any binary; regenerating them needs a copy of the RIPscrip 1.54 specification, which is not distributed here.

This product uses RIPscrip, a graphics protocol language published by TeleGrafix Communications, Inc. RIPscrip, RIPaint, RIPdraw, and RIPterm are trademarks of TeleGrafix Communications, Inc. RIPley is an independent implementation and is not affiliated with or endorsed by TeleGrafix Communications, Inc.
