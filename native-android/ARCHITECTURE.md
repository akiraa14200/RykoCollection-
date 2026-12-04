# Native Android architecture

This document is the source-of-truth for organizing the native app as it grows. The migration is incremental: keep current working screens and move one responsibility at a time with a build/test checkpoint after each extraction.

## Current module
- :app — Android application, Compose UI, repositories, Room, background work and integrations.
- ui/ — current screen implementations and UI state. RykoApp.kt is the navigation/composition root; do not add new feature screens to this file.
- data/ — current repositories, API models/providers, Room database and cache.
- ui/theme/ — app theme.

## Target package boundaries (within :app)

```
com.rykocollection.app/
  app/                 # Application setup and activity entry points
  core/
    cache/             # Shared response cache and cache policies
    database/          # Room database, migrations and DAOs
    network/           # Connectivity, HTTP policy and API infrastructure
    images/            # Shared Coil ImageLoader and image policies
    performance/       # Startup tracing and benchmark support
    designsystem/      # Reusable visual components and tokens
  data/
    anilist/           # AniList API models and repository
    catalogue/         # Jikan/Kitsu and provider abstractions
    newsroom/          # News feed data source
    video/             # YouTube/NewPipe data source
    library/           # Library persistence and sync
  feature/
    home/ browse/ details/ rankings/ newsroom/ library/ video/ account/ profile/
  ui/                  # Temporary compatibility layer for existing screens
```

## Rules for future changes
1. Compose screens render state and forward user actions; networking and database operations belong in repositories/use cases.
2. ViewModels own screen state and lifecycle-bound work. Do not introduce a ViewModel just to wrap a single pure function.
3. Public catalogue/feed responses may use the bounded shared cache. Account, profile, admin and user-write data must remain user-scoped and must not enter the public cache.
4. Room is the durable local source for user-owned library data. Migrations must preserve existing user data.
5. Network and image clients are application-scoped singletons; do not create a new client/loader for every composable.
6. Large feeds use stable lazy-list keys. Adopt Paging 3 only for genuinely unbounded lists; do not paginate small fixed Home shelves.
7. New dependencies require a concrete use case and an APK-size/build check.
8. Keep UI behavior, routes, colors and existing features unchanged during architecture/performance work.
9. Each refactor should be small, compile independently and be followed by CI verification.

## Incremental extraction order
1. Centralize app-scoped image loading and network policy.
2. Extract shared cache/database code behind core interfaces while retaining compatibility APIs.
3. Split data providers by domain.
4. Split the navigation root from feature screen implementations.
5. Add baseline-profile and macrobenchmark coverage before tuning performance based on assumptions.
## Change workflow

- Work on an isolated feature branch and keep the last known-good branch untouched until validation passes.
- Before merging: assemble the debug APK, run unit tests, inspect dependency and APK-size changes, and review the changed-file list.
- A performance claim must be backed by a repeatable Macrobenchmark or Android Studio profiler capture; do not infer speed gains from code appearance alone.
- Keep generated profiles and benchmark-only dependencies out of the production runtime classpath.
