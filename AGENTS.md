# Telegami Development Guide

Essential information for agents working on the Telegami Xposed module project.

## Build Commands

```bash
# Build debug APK
./gradlew assembleDebug

# Build release APK (requires keystore configuration)
./gradlew assembleRelease

# Clean build
./gradlew clean

# Install debug build to connected device
./gradlew installDebug

# Bump version (patch/minor/major)
./gradlew bumpVersion -Ptype=patch  # default
./gradlew bumpVersion -Ptype=minor
./gradlew bumpVersion -Ptype=major
```

`assembleRelease` is signed when `keystore.properties` exists; without it the
build produces `app-release-unsigned.apk`, so debug builds and tests work on a
fresh clone.

## Versioning

- Bump `version.properties` with every code change: patch for fixes, minor for
  user-visible features, major for breaking changes. Skip the bump for
  docs-only changes.
- Never create or push a tag unless explicitly asked. A tag (`vX.Y.Z`) **is** a
  release: it triggers the Build & Release workflow.
- Skipping releases is fine; version numbers may skip. A bump does not imply a
  release.

## Releasing

Only when asked to release. `bumpVersion` writes `version.properties` after the
build starts, so run it as its own step, then build:

```bash
./gradlew bumpVersion -Ptype=patch   # or minor/major
git add version.properties && git commit -m "chore: bump version"

VERSION=$(sed -n 's/^versionName=//p' version.properties)
git tag "v$VERSION"                  # must equal versionName; the workflow rejects other tags
git push origin main "v$VERSION"     # publishes APK + SHA256 under this tag
```

Tags are plain `vX.Y.Z`. `versionCode` is not part of the tag.

The release workflow mirrors the APK to
`Xposed-Modules-Repo/com.aoya.telegami` using `XPOSED_REPO_TOKEN`. That token
needs write access to the store repo (a classic PAT with `repo` scope works;
fine-grained tokens fail for outside collaborators). The store tags releases
as `<versionCode>-<versionName>`. The manual `Sync to Xposed-Modules-Repo`
workflow backfills an older release.

## Testing

```bash
# Run all unit tests
./gradlew test

# Run a specific test class
./gradlew test --tests "com.aoya.telegami.hooks.AllowedDeleteQueueTest"

# Run tests with detailed output
./gradlew test --info

# Mapping script tests (stdlib unittest, no extra dependency)
uv run python -m unittest discover -s tests
```

## Lint and Code Quality

```bash
# Run Android lint checks
./gradlew lint

# Run lint on debug build
./gradlew lintDebug
```

## Project Structure

- **Package**: `com.aoya.telegami`
- **Main Entry**: `Telegami.kt` - Application singleton
- **Hook System**: `utils/Hook.kt` - Base class for Xposed hooks
- **Configuration**: `core/Config.kt` - User preferences
- **Database**: `data/AppDatabase.kt` - Room database

### Key Directories
- `hooks/` - Xposed hook implementations
- `core/` - Core utilities, i18n, obfuscation handling
- `utils/` - Helper classes
- `virt/` - Virtual classes mirroring Telegram's internal structure
- `data/` - Database entities and DAOs

## Code Style Guidelines

**Configured in `gradle.properties`**: `kotlin.code.style=official`

### Kotlin Conventions
- **4-space indentation**, no tabs
- **camelCase** for variables and functions
- **PascalCase** for classes and objects
- **UPPER_SNAKE_CASE** for constants

### Import Organization
```kotlin
// Android framework imports first
import android.app.Activity
import android.content.Context

// Third-party libraries
import de.robv.android.xposed.XC_MethodHook
import com.google.gson.Gson

// Project imports (grouped by package)
import com.aoya.telegami.Telegami
import com.aoya.telegami.utils.Hook
import com.aoya.telegami.core.Config
```

### Naming Conventions
- **Boolean** variables: `isEnabled`, `hasConfig`, `shouldProcess`
- **Hook classes**: descriptive feature names like `HideSeenStatus`, `ShowDeletedMessages`
- **Utility functions**: simple action names like `logd`, `loge`, `findClass`

### Error Handling
- Use **custom logger** from `utils/Logger.kt`
- **Log levels**: `v()`, `d()`, `i()`, `w()`, `e()`
- Extension functions `logd()`, `loge()` available on any object
- **Build configuration** controls logging: `BuildConfig.ENABLE_LOGS`
- Always log errors with context

```kotlin
try {
    // risky operation
} catch (e: Exception) {
    loge("Failed to initialize hook", e)
}
```

### Hook Implementation Pattern
```kotlin
class FeatureHook : Hook("hook_name", "Hook description") {
    override fun init() {
        findAndHook(
            className = "org.telegram.messenger.TargetClass",
            methodName = "targetMethod",
            stage = HookStage.BEFORE,
            filter = { isEnabled },
            consumer = { param ->
                param.setResult(null)
            }
        )
    }
}
```

### Configuration
- **Hook settings** stored in `Config` object
- Enable/disable: `Config.setHookEnabled(name, enabled)`
- Check state: `Config.isHookEnabled(name)`

### Database
- **Room database** via `Telegami.db`
- **DAOs** for database operations
- **Entities** for data models

### Class Loading
- Use `Telegami.loadClass()` for Telegram classes
- Obfuscated names resolved through `ResolverManager`
- Use `Hook.findClass()` for class finding

## Development Workflow

### Adding New Hooks
1. Create hook class extending `Hook` in `hooks/` package
2. Implement `init()` method with hook logic
3. Add hook to `HookManager` initialization
4. Add configuration option in settings if needed
5. Test with both debug and release builds

### Virtual Classes
- Mirror Telegram's internal structure in `virt/`
- Keep in sync with actual Telegram classes
- Update obfuscation mappings when Telegram updates

## Build Variants

- **Debug**: `applicationIdSuffix = ".debug"`, `versionNameSuffix = "-DEBUG"`, `ENABLE_LOGS = true`
- **Release**: `ENABLE_LOGS = false`, minification disabled (currently)

## Important Notes

- This is an **Xposed module** - hooks run in target process context
- **Obfuscation handling** is critical for compatibility
- **Multi-client support** - handle different Telegram variants
- **Privacy considerations** - handle user data responsibly