plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Version scheme (deterministic, no clock or git input): edit these four numbers only.
//   versionName = MAJOR.MINOR.PATCH[-rcN]
//   versionCode = MAJOR*1_000_000 + MINOR*10_000 + PATCH*100 + (N for -rcN, 99 for a final release)
// 0.9.0-rc1 -> 90001; 0.9.0 final -> 90099; 0.9.1-rc1 -> 90101. Always increases while N < 99.
val verMajor = 1
val verMinor = 0
val verPatch = 13
val verRc = 0          // 0 means a final release (no suffix). 1.0.13 = 1001399. 1.0.12 = 1001299. 1.0.11 = 1001199. 1.0.10 = 1001099. 1.0.9 = 1000999. 1.0.8 = 1000899. 1.0.7 = 1000799. 1.0.6 = 1000699. 1.0.5 = 1000599. 1.0.4 = 1000499. 1.0.3 = 1000399. 1.0.2 = 1000299. 1.0.1 = 1000199. 1.0.0 = 1000099. 0.9.2-rc1 = 90201. 0.9.1 = 90199 (privacy fixes #19, #20, #21). 0.9.0 public beta = 90099 (ri-pub-0.9.0, 2026-12-13). rc1 = 90001 (1d650d8 test-signed, 746989a debug); rc2 = 90002 (ca32dd3, built, not delivered); rc3 = 90003 (ri-final-1212 with RI-E 19aae3d); rc4 = 90004 (ri-rc4-1213); rc5 = 90005 (ri-rc5-1213); rc6 = 90006 (ri-rc6-1213); rc7 = 90007 (ri-rc7-1213)
// Qualification only (SIGNING.md, same-key upgrade test): -PripleyQualVersionBump=N builds the same source with
// versionCode + N and versionName "<name>-qualbumpN". Never used for a distributed build.
val qualBump = (project.findProperty("ripleyQualVersionBump") as String?)?.toInt() ?: 0
val appVersionName = "$verMajor.$verMinor.$verPatch" + (if (verRc > 0) "-rc$verRc" else "") + (if (qualBump > 0) "-qualbump$qualBump" else "")
val appVersionCode = verMajor * 1_000_000 + verMinor * 10_000 + verPatch * 100 + (if (verRc > 0) verRc else 99) + qualBump

android {
    namespace = "com.barelybooting.rip"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }
    ndkVersion = "30.0.16248370"

    defaultConfig {
        // The application identifier is kept from the alpha (brief, section 1).
        applicationId = "com.barelybooting.rip"
        minSdk = 29
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
        externalNativeBuild {
            cmake {
                arguments += "-DANDROID_STL=none"
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "4.1.2"
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_25
        targetCompatibility = JavaVersion.VERSION_25
    }

    buildTypes {
        release {
            // R8 and the release signing policy are M6 work (brief, sections 10 and 14).
            isMinifyEnabled = false
        }
    }

    sourceSets {
        // Synthetic fixtures from tests/native-host/make_synthetic.py (committed, repo-safe). Private corpus is never used here.
        getByName("androidTest") {
            assets.srcDir("../tests/native-host/synthetic")
        }
    }

    testOptions {
        unitTests.all {
            it.useJUnitPlatform()
            // Optional: a local production capture for RipTextWindowTest (never committed; see that test).
            System.getProperty("ripley.prodCapture")?.let { p -> it.systemProperty("ripley.prodCapture", p) }
        }
    }

    packaging {
        resources {
            // Duplicate metadata from the test-only sshd and netty jars (androidTest only). INDEX.LIST is an
            // optional class index; DEPENDENCIES is licence metadata.
            excludes += "META-INF/DEPENDENCIES"
            excludes += "META-INF/INDEX.LIST"
            // Netty version stamp, identical across its jars (androidTest only).
            pickFirsts += "META-INF/io.netty.versions.properties"
        }
    }
}

kotlin {
    jvmToolchain(25)
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.jsch)
    // Ed25519 signature verification for JSch on Android below API 33 (see transport/Connection.kt). Not registered as a JCA provider.
    implementation(libs.bouncycastle.bcprov)

    testImplementation(libs.junit.jupiter.api)
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
    // Test-only SSH server (MINA SSHD). It is not packaged into the app.
    testImplementation(libs.apache.sshd.netty)

    // Device-level tests (app/src/androidTest). The SSH server runs in the test process on device loopback.
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.apache.sshd.netty)
}
