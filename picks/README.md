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
message; missing availability key uses conservative TMDB Mexico availability;
missing OMDb key skips optional ratings.

**BuildConfig embeds credentials in the APK; this is not secure secret storage.**
To keep generated credential-bearing files out of `picks/`, build directories are
under `/private/tmp/cleanyourtv-picks-build/`. Expected signed APK:

`/private/tmp/cleanyourtv-picks-build/app/outputs/apk/release/app-release.apk`

Only distribute this personal sideloaded build to trusted devices. Temporary
directory cleanup also removes generated builds; rerun Gradle to recreate them.

## Behavior and boundaries

- Three independently loaded rows: global trends, household-provider popularity,
  and merged anime trends. Cards show posters, optional ratings, service and country.
- Household services and VPN country order live in `Rules.java`. Mexico always wins
  over VPN. Unknown availability permits only TMDB-confirmed household service in
  Mexico; a definitive empty availability response does not use that fallback.
- General JSON source responses and posters expire after six hours. Streaming
  Availability and OMDb expire after fourteen days. Availability data and quota
  ledger live in app-private `filesDir`; other responses/posters use `cacheDir`.
- Fresh availability requests reserve one of thirty daily slots **before** sending,
  including failures. The ledger persists across restart, uses the device's local
  calendar date, refuses corrupt/future state, and serializes reservations across
  overlapping Activity instances. Clearing app data resets it; do not clear app
  data to bypass the provider's quota.
- Jikan, Kitsu and AniList start independently. Failures are skipped. Anime titles
  merge through normalized English/romaji aliases and rank by distinct source
  count, then best source rank. TMDB Japanese animation is the fallback if feeds
  fail, matches are absent, or no matched title passes availability filtering.
- HTTPS calls have 4-second connection/read timeouts plus a 9.5-second disconnect
  guard. Requests are not retried automatically. Responses are bounded to 4 MiB.
- Deep links use `ACTION_VIEW`; unavailable/invalid links fall back to each service's
  leanback launch intent. VPN selections show the Windscribe reminder first.
- `onResume` refreshes expired responses without main-thread disk/network I/O.
  Empty/failed rows can retry on resume after one minute. Cards stream in as they
  pass filtering, before optional ratings complete. Images have an 8 MiB memory
  cache and a 24 MiB disk budget.

## Verification and source references

JUnit 4 tests cover availability preference/exclusion, normalization, alias merging
and ranking, expiry, persisted/concurrent daily quotas, synthetic JSON fixtures,
request construction, optional/missing keys, fallback behavior and row isolation.
Parsers and orchestration do not depend on BuildConfig or Android UI classes.

During implementation, the requested Gradle command stopped before configuration:
the sandbox denied the home-directory Gradle lock write. A copied temporary
Gradle cache also failed because local socket binding was denied, including with
daemon-disabled flags. **No RED/GREEN result, successful compilation, signed APK,
device navigation or deep-link execution has been observed in this environment.**
The tests were authored before their implementations, but remain unexecuted.

The secret-prefix scan returned no matches. Independent static verification found
three defects, corrected with regression tests: overlapping-Activity quota races,
stale refreshed country/link bindings, and anime fallback before final filtering.
Runtime verification remains necessary; T3 device installation is out of scope.

API references used for endpoint/schema alignment:

- [TMDB discover](https://developer.themoviedb.org/reference/discover-movie)
- [Streaming Availability quickstart](https://docs.movieofthenight.com/guide/quickstart)
  and [show model](https://docs.movieofthenight.com/resource/shows)
- [Kitsu JSON:API](https://kitsu.docs.apiary.io/)
- [Jikan v4](https://docs.api.jikan.moe/)
- [AniList GraphQL](https://docs.anilist.co/guide/introduction)
- [OMDb](https://www.omdbapi.com/)

No live API calls were made for verification. Fixtures are small handwritten
examples, not recorded provider responses. AniList documentation returned HTTP 403
and full show-model documentation timed out during lookup; those parsers follow
the task's supplied fields. Provider availability/deep-link behavior needs live
verification. TMDB text attribution is explicitly allowed by this task.
