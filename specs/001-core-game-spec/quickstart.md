# Quickstart: Syncro Development Setup

**Branch**: `001-core-game-spec` | **Date**: 2026-05-11

---

## Prerequisites

| Tool | Version | Install |
|------|---------|---------|
| JDK | 26 | [adoptium.net](https://adoptium.net) or `sdk install java 26-tem` |
| Android SDK | API 26+ | Android Studio or `sdkmanager` |
| Kotlin | 2.3 (via Gradle) | managed automatically by Gradle |
| Gradle | 8.x (via wrapper) | `./gradlew` — no separate install needed |

Verify JDK:
```bash
java -version   # must show 26
```

---

## Initial Project Bootstrap

The repository currently has no Gradle project. Run the KMP wizard or scaffold manually:

```bash
# Option A: JetBrains KMP wizard (recommended)
# Download from: https://kmp.jetbrains.com
# Select: "Compose Multiplatform" + Desktop + Android targets
# Project name: syncro
# Package: syncro

# Option B: Manual — create settings.gradle.kts
cat > settings.gradle.kts << 'EOF'
rootProject.name = "syncro"
include(":domain", ":app", ":composeApp")
EOF
```

---

## Module Build Files

### `domain/build.gradle.kts`
```kotlin
plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.kotlinSerialization)
}

kotlin {
    jvm("desktop")
    androidTarget()

    sourceSets {
        commonMain.dependencies {
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}
```

### `app/build.gradle.kts`
```kotlin
plugins {
    alias(libs.plugins.kotlinMultiplatform)
}

kotlin {
    jvm("desktop")
    androidTarget()

    sourceSets {
        commonMain.dependencies {
            implementation(project(":domain"))
            implementation(libs.kotlinx.coroutines.core)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}
```

### `composeApp/build.gradle.kts` (abbreviated)
```kotlin
plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.jetbrainsCompose)
    alias(libs.plugins.androidApplication)
}

kotlin {
    androidTarget()
    jvm("desktop")

    sourceSets {
        commonMain.dependencies {
            implementation(project(":app"))
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
        }
        val desktopMain by getting {
            dependencies {
                implementation(compose.desktop.currentOs)
            }
        }
    }
}
```

### `gradle/libs.versions.toml` (key entries)
```toml
[versions]
kotlin = "2.3.0"
compose = "1.8.0"         # check latest Compose MP release
coroutines = "1.10.0"
serialization = "1.8.0"
junit5 = "5.11.0"

[libraries]
kotlinx-coroutines-core = { module = "org.jetbrains.kotlinx:kotlinx-coroutines-core", version.ref = "coroutines" }
kotlinx-coroutines-test = { module = "org.jetbrains.kotlinx:kotlinx-coroutines-test", version.ref = "coroutines" }
kotlinx-serialization-json = { module = "org.jetbrains.kotlinx:kotlinx-serialization-json", version.ref = "serialization" }
kotlin-test = { module = "org.jetbrains.kotlin:kotlin-test", version.ref = "kotlin" }
junit5-engine = { module = "org.junit.jupiter:junit-jupiter-engine", version.ref = "junit5" }

[plugins]
kotlinMultiplatform = { id = "org.jetbrains.kotlin.multiplatform", version.ref = "kotlin" }
kotlinSerialization = { id = "org.jetbrains.kotlin.plugin.serialization", version.ref = "kotlin" }
jetbrainsCompose = { id = "org.jetbrains.compose", version.ref = "compose" }
androidApplication = { id = "com.android.application", version = "8.5.0" }
```

---

## Build & Run

```bash
# Run all tests (domain + app + ui)
./gradlew check

# Run domain tests only
./gradlew :domain:check

# Run desktop app
./gradlew :composeApp:run

# Build desktop distributable
./gradlew :composeApp:packageDistributionForCurrentOS

# Build Android debug APK
./gradlew :composeApp:assembleDebug
```

---

## Project Verification Checklist

After bootstrapping, verify:

- [ ] `./gradlew :domain:check` passes with zero test failures
- [ ] `./gradlew :app:check` passes
- [ ] `./gradlew :composeApp:run` opens a blank desktop window
- [ ] `domain` module has no compile-time dependency on `app` or `composeApp`
  (`./gradlew :domain:dependencies` should show no reference to `:app` or `:composeApp`)
- [ ] `app` module has no compile-time dependency on `composeApp`

---

## Key Development Commands

| Task | Command |
|------|---------|
| Run tests with coverage | `./gradlew check` |
| Lint (Detekt) | `./gradlew detekt` |
| Format (ktlint via Detekt) | `./gradlew detektFormat` |
| Generate dependency graph | `./gradlew :composeApp:dependencies` |
| Clean build | `./gradlew clean` |

---

## Layer Boundary Quick Reference

| What you're adding | Where it goes |
|-------------------|---------------|
| Game entity or simulation logic | `domain/commonMain` |
| ViewModel, game loop, service | `app/commonMain` |
| Composable, Canvas render, UI state | `composeApp/commonMain` |
| Desktop file I/O, window config | `composeApp/desktopMain` |
| Android entry point, file I/O | `composeApp/androidMain` |
| Tests for simulation correctness | `domain/commonTest` |
| Integration tests (day/night cycle) | `app/commonTest` |
