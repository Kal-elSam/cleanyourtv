# Recomendados — Watch Picks

Standalone Java Android TV app (`com.gathin.picks`, Android 8.0+, SDK 34).
It contributes a consent-controlled module card without changing the launcher.

## Build

```sh
cd picks
JAVA_HOME=/opt/homebrew/opt/openjdk@17 \
ANDROID_HOME=/opt/homebrew/share/android-commandlinetools \
./gradlew testDebugUnitTest assembleRelease --console=plain
```

Gradle 8.9 / Android plugin 8.5.2 match `launcher/`. Release uses Android's debug
signing configuration, matching the launcher's sideloading approach. No install step runs.
Set `sdk.dir` in ignored `local.properties` if necessary.

Optional repo-root `secrets.properties` keys: `TMDB_TOKEN` (TMDB v3 API key),
`STREAMING_AVAILABILITY_KEY`, `OMDB_KEY`. Missing file/keys produce empty BuildConfig
fields. No keys are included in source. A missing TMDB key displays a Spanish setup
message; a missing Streaming Availability key only means cards open the service app without a deep link;
missing OMDb key skips optional ratings.

**BuildConfig embeds credentials in the APK; this is not secure secret storage.**
To keep generated credential-bearing files out of `picks/`, build directories are
under `/private/tmp/cleanyourtv-picks-build/`. Expected signed APK:

`/private/tmp/cleanyourtv-picks-build/app/outputs/apk/release/app-release.apk`

Only distribute this personal sideloaded build to trusted devices. Temporary
directory cleanup also removes generated builds; rerun Gradle to recreate them.

## Behavior and boundaries

- **Screen**: tabs Inicio · Películas · Series · Anime · Asiáticas plus a "Filtros"
  button; a hero (focused title's backdrop, details, a large "▶ Ver en <servicio>"
  button); rows of 16:9 cards; no on-screen hint bar (the TMDB credit is at the bottom of the
  filter screen). Inicio has three rows (Tendencias globales, Lo más popular en tus
  servicios, Series coreanas y asiáticas); anime lives in its own tab.
- **D-pad**: every focusable gets a thick white border, glow and a calm 1.06 scale.
  Down from the tabs reaches the hero button; Up from the first row reaches it too,
  and Up from it returns to the tabs. Edges swallow the key instead of losing focus.
  "Filtros" opens a full-screen, two-column screen like Android TV Settings:
  categories on the left (Servicios, Año, Disponibilidad, Nota mínima, Géneros, each
  with its current value, plus "Restablecer"), the focused category's options on the
  right as a wrapping grid. Up/Down change category, Right enters the grid, Left from
  its first column returns, OK toggles. Changes apply to the rows at once and are
  saved; selected tiles are filled with a check mark (every service shows it while
  "all" is active, and deselecting the last one selects all again). Service tiles use
  the TMDB provider logos; genre names are all in Spanish, movie and series genres
  with the same name merged. Back closes the screen, or exits.
- **Availability** comes only from TMDB watch providers (flatrate): Mexico by
  provider id (ad tiers and channels included), the VPN countries by provider name.
  Default filters show only what plays in Mexico; "Con VPN" is enabled from Filtros.
  Saved filters carry a version (`v3`); older saved values reset to the defaults.
- **Streaming Availability** is called only when the user presses a card or the hero
  button, to get the deep link for the chosen service and country (14-day per-title
  cache, 30 fresh lookups a day). Without a link the service app is launched.
- **Volume**: 3 TMDB pages per list; per-service discover (MX, flatrate) for every
  service, current-year query first then popularity, de-duplicated. Requests share a
  gate of 8 concurrent calls; TMDB lists are cached ~6 h, watch providers 7 days,
  OMDb 14 days. OMDb ratings load lazily for the focused title and visible cards.
- Anime merges Jikan, Kitsu and AniList (skipped when failing) with TMDB Japanese
  animation as fallback. Asiáticas splits Korean, Chinese, Japanese (live action) and
  Thai.
- Household services and VPN country order live in `Rules.java`; Mexico always wins
  over VPN. Deep links use `ACTION_VIEW` sent to the service package with `source=30`
  in a fresh task; VPN selections show the Windscribe reminder first.
- Text is Outfit (copied from the launcher, OFL, see `FONT-LICENSE-OFL.txt`); body
  text is at least 20 units, near-white over a strong scrim. Sizes are written for a
  1440x810 unit screen and scale with the real display. Motion is soft (400 ms
  backdrop crossfade) and follows the system animator scale.
- HTTPS calls have 4-second connection/read timeouts plus a 9.5-second disconnect
  guard, no automatic retries, responses bounded to 4 MiB. Images are downsampled
  RGB_565 with a size-capped memory cache and a 96 MiB disk cache.
- `onResume` refreshes expired responses without main-thread I/O; empty or failed rows
  retry after one minute.

## Verification and source references

JUnit 4 tests cover provider-id mapping and the availability decision from TMDB
fixtures, the filter model (defaults, multi-select, summary, version reset), tab/row
assembly and de-duplication, request construction and paging, the request gate,
quota and cache expiry, parsers and anime merging. Logic does not depend on
BuildConfig or Android UI classes. The UI itself is checked on the TV, not in unit tests.

API references: [TMDB discover](https://developer.themoviedb.org/reference/discover-movie),
[TMDB watch providers](https://developer.themoviedb.org/reference/movie-watch-providers),
[Streaming Availability](https://docs.movieofthenight.com/guide/quickstart),
[Kitsu](https://kitsu.docs.apiary.io/), [Jikan v4](https://docs.api.jikan.moe/),
[AniList](https://docs.anilist.co/guide/introduction), [OMDb](https://www.omdbapi.com/).
