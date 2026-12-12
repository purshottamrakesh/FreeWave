# Contributing to FreeWave

Thank you for your interest in contributing to **FreeWave**! FreeWave is built in clean, modular chunks so every layer stays easy to test, review, and maintain.

## Development Workflow

1. **Read the Architecture Plan:** Check [docs/IMPLEMENTATION_PLAN.md](docs/IMPLEMENTATION_PLAN.md) before starting work on a new chunk or feature so packages and dependencies stay aligned.
2. **Branch from `main`:**
   - `feat/<short-name>` for new features
   - `fix/<short-name>` for bug fixes
   - `docs/<short-name>` for documentation updates
3. **Follow Kotlin Official Style:** `kotlin.code.style=official` is enabled in `gradle.properties`.
4. **Keep Room Schemas Tracked:** Whenever you modify a `@Entity` or bump `@Database(version = ...)`, commit the updated JSON schema file generated inside `app/schemas/`.
5. **Keep Secrets & Local Paths Out of Git:** Never commit `local.properties`, keystores (`*.jks`, `*.keystore`), or machine-specific paths.

## Verification Checklist

Run both checks locally before opening a pull request:

```bash
./gradlew testDebugUnitTest assembleDebug
```

## Pull Request Guidelines

- Keep PRs focused on a single feature, fix, or chunk milestone.
- Add or update unit tests for new database queries, preferences, parsers, or DSP math.
- Fill out the PR template clearly, including any tested Android API levels or device notes for UI/audio changes.
