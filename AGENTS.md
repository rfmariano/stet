# Stet — Agent Guide

## Project Overview
Stet (`it.rfmariano.stet`) is an open-source, private, on-device Android book ranking and discovery app built with Kotlin, Jetpack Compose, Material 3 Expressive (`1.5.0+`), and Navigation 3.

## Architecture
- `model/`: Serializable domain and discovery data models (`BookModels.kt`, `DiscoveryModels.kt`).
- `data/`: Atomic local JSON storage (`BookRepository.kt`), RFC4180 StoryGraph CSV parser (`StoryGraphCsvParser.kt`), singleton CC0 graph loader (`TasteGraphStore.kt`), starter demo seed (`StarterShelfSeed.kt`), and multi-source book/cover/preview clients (`data/source/`).
- `domain/`: Pure JVM business logic split into acyclic packages:
  - `text/`: ISBN-10/13 normalization (`978`/`979` aware), hoisted regexes + ASCII fastpath title normalization, language detection.
  - `graph/`: Compact binary `.fcfg` v2/v3/v4 taste graph (`TasteGraph.kt`) using primitive CSR arrays (with offline `coverId`, `localizedTitles`, and `secondaryWorkKeys` in v4).
  - `ranking/`: Glicko-1 pairwise rating engine, Swiss matchmaker, binary-search Quick Place, editorial tiers.
  - `preference/`: Primitive gradient-descent signed taste model (`PreferenceModel.kt`) and theme taxonomy.
  - `discovery/`: Author-aware deduplication, series progression guard, two-stage CF scorer, discovery engine, edition localizer, MMR diversity reranker.
  - `planner/`: CSP + Simulated Annealing Reading Plan Builder on a unified affinity scale.
- `ui/`: Material 3 Expressive editorial bookshop theme, shared components, focused ViewModels (`shelf`, `duel`, `discover`, `detail`, `settings`), modals, and edge-to-edge `StetNavHost` with root `SnackbarHost`.

## Build & Test Commands
- Unit tests: `./gradlew :app:testDebugUnitTest`
- Lint: `./gradlew :app:lintDebug`
- Debug APK: `./gradlew :app:assembleDebug`
- Release APK/AAB (R8 minified): `./gradlew :app:assembleRelease :app:bundleRelease`
- Regenerate CC0 Taste Graph: `tools/.venv/bin/python tools/build_cc0_graph.py --output app/src/main/assets/stet_taste_graph.fcfg`

## Conventions
- Keep all domain logic pure JVM Kotlin with zero Android framework imports so unit tests run fast without Robolectric.
- Run all heavy ML/CF/search work off the main thread (`Dispatchers.Default` / `Dispatchers.IO`).
- Keep `dependenciesInfo.includeInApk = false` and strictly open, F-Droid-compliant graph assets (CC0/PD + attributed `CC BY 4.0` in `DATA_LICENSES.md`).
- Follow Conventional Commits (`feat:`, `fix:`, `chore:`, `build:`, `test:`, `docs:`).
