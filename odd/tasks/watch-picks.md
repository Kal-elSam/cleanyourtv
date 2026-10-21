# Watch Picks — trending movies, series and anime the household can actually watch
Objective: a separate Android TV app (`picks/`) with recommendation rows, shown as a module card in the CleanYourTV launcher.
Branch: main (pushed to fork branch `sony-bravia-vh21`, per owner: "aqui no necsitamos rama"). Delivery: exception-ok (personal fork). Test runner: `cd picks && JAVA_HOME=/opt/homebrew/opt/openjdk@17 ./gradlew testDebugUnitTest assembleRelease`.

## Specs

- **S1 — Recommendations, not ads.** User: "agregar como recomedencaciones de o un top de peliculas y series, es decir un aprtado especial donde podamos ver esto y escoger para poder ver, hay varias pais gratis donde dan recoemdnaciones, pero no como anuncios diorectamtne". A dedicated screen with rows of titles; picking one opens it in the streaming app.
- **S2 — Global, but watchable.** User: "no solo de mexico, si no en general, pero qque si tengamos acceso en mexico o por la vpn". Titles come from global trends; a title is shown only if it is on one of the household services in Mexico ("Disponible aquí") or in a VPN country ("Vía VPN: <country>"). Household services (Streaming Availability ids): netflix, prime, disney, hbo, apple, paramount, crunchyroll. Mercado Play is not covered by any source and is out of scope. ASSUMPTION: VPN countries default to us, ca, gb, es, jp, configurable in one constant/config.
- **S3 — Combine sources.** User: "entre mas ociones tengamos para combinar seria mejor". TMDB (trending + metadata + posters), Streaming Availability (per-country availability + deep links), OMDb (IMDb/RT/Metacritic ratings).
- **S4 — Anime.** User: "y para anime?" and pointed to AniList (https://docs.anilist.co/guide/introduction) and Jikan (https://docs.api.jikan.moe/). Anime row merges Jikan (top airing), Kitsu (trending), AniList (trending), TMDB (Japanese animation) as fallback. Any source failing or timing out is skipped; the row is never empty while TMDB answers.
- **S5 — No single-service row.** User on "Top 10 Netflix México": "no me gusta, por que solo de netflix?". Rows: "Tendencias globales", "Lo más popular en tus servicios" (TMDB discover across all household providers), "Anime en tendencia".
- **S6 — Keys never committed.** Keys are read at build time from repo-root `secrets.properties` (git-excluded) into BuildConfig. A build without the file must still compile (empty keys → rows show a "missing key" state, no crash).
- **S7 — Quota and resilience.** Streaming Availability free plan is 1,000 requests/month (hard cap): cache each title's availability for 14 days and cap fresh lookups at 30/day. All source responses cached on disk ~6 h; network timeouts ≤10 s per call; one source failing never blocks the others.
- **S8 — Launcher integration.** The app declares a module card per `docs/specs/card.md` so it appears as a tile in the CleanYourTV launcher, plus a normal LEANBACK_LAUNCHER entry.
- **S9 — Attribution.** TMDB logo + "This product uses the TMDB API but is not endorsed or certified by TMDB." on the screen.

- **S10 — Filters.** User: "ahce falta agregar filtros, me gusta mas la idea de tener la copiones dispnibles". A filter bar above the rows: Tipo (Todo / Películas / Series / Anime), Servicio (toggle each household service), Disponibilidad (Solo aquí / Incluir VPN), Año (2026 default / Últimos 2 años / Todos), Género. Filters apply to every row; the choice is remembered on the device.
- **S11 — Current year first.** User: "tmbien ver princpalmente lo actual, es decir lo del ano en curso". Default year filter is the current calendar year; within each row, current-year titles rank first.
- **S12 — Korean / Asian series.** User: "tambien necsitamos un apartado de seres coreanas y/o asiaticas". New row "Series coreanas y asiáticas": TMDB TV discover with original language ko, zh, ja, th (excluding animation, genre 16), same availability filter as S2.
- **S13 — Recomendados is the hub (option A).** User: "esta app sera base central de todo asi que es impoorante que sea com oque lo pincipal que este aclncaro" and chose "A": the Recomendados tile is always the first dock tile in the launcher, regardless of sort_by_usage.

- **S14 — Full UI redesign.** User: "hay que mejjorar 100% el ui de la aplicacin por que es demasiaso gnerica y mala, los filtros son demasiasdo rudimentarios tambien" and approved the proposed design ("sí, avanza con ese diseño"): hero area with the focused title's backdrop, title, year, genres, ratings, short synopsis, "Ver en <servicio>" and availability badge, smooth backdrop crossfade and ambient glow like the launcher; top tabs Inicio · Películas · Series · Anime · Asiáticas; side filter panel with all options visible (service chips with logos, Año 2026 / 2025 / Anteriores, multi-select genres, Disponibilidad Aquí / Con VPN, nota mínima 7+ / 8+), a summary line and "Limpiar"; larger landscape cards with service logo and VPN marker, focus scale like the launcher tiles; skeleton loading.
- **S15 — Many more titles, every service.** User: "tambien veo demasiadas pocas peliculas, tampoco esta coenctados lso demas servicios que si tenemos". Availability for showing a title comes from TMDB watch providers (all countries, no quota); Streaming Availability is used only on click to get the deep link (cached). Several TMDB pages per source, and per-service discover so Max, Paramount+ and Apple TV+ are represented.

## Tasks

| ID | Specs | Route | Status | Evidence |
|----|-------|-------|--------|----------|
| T1 | S2 S3 S4 S5 S6 S7 | delegated (team-builder-codex; Writer reason: heavy independent unit, owner's Codex override) | done | b4055df; 42 unit tests pass (parent ran them: Codex sandbox could not run Gradle) |
| T2 | S1 S8 S9 | delegated after T1 (same writer) | done | b4055df; rows render on TV with live data, TMDB attribution shown |
| T3 | S1 S2 | inline: install on TV, verify rows and deep links per service | in progress | Netflix/Prime/Disney+ open the title (owner confirmed) after sending the link to the service package with source=30 in a fresh task; Crunchyroll TV app only takes crunchyroll://series/<id> (adb-confirmed), mapped by Rules.appLink; owner confirmed Crunchyroll opens from the app; 46 tests pass. Max, Paramount+, Apple TV+ and the anime row not yet exercised |

| T4 | S10 S11 S12 | delegated (team-builder; Writer reason: parallel units with disjoint surfaces, T5 inline) | done | 57 tests pass (parent re-ran); TV: filter bar works, Asian row shows 2026 titles (Netflix/Prime). Year-merge tests written after code (no observed RED) |
| T5 | S13 | inline (launcher pinned_app) | done | UsageOrder.pinFirst RED→GREEN, launcher suite green; screenshot: Recomendados first in dock |

| T6 | S14 S15 | delegated (team-builder; Writer reason: context backstop, large UI unit) | done (pending owner check on TV) | 104 tests pass (parent re-ran); installed, hero + tabs + landscape cards render with live data |

## Log

- L1 (2026-10-21) User: "queiro saber si es posible, agregar como recomedencaciones de o un top de peliculas y series, es decir un aprtado especial donde podamos ver esto y escoger para poder ver, hay varias pais gratis donde dan recoemdnaciones, pero no como anuncios diorectamtne me explico?"
- L2 User: "pero no solo de mexico, si no en general, pero qque si tengamos acceso en mexico o por la vpn, investiga si hay mas opciones aparte de tmdb entre mas ociones tengamos para combinar seria mejor"
- L3 User: "y para anime?" → AniList docs link; later Jikan docs link.
- L4 User: "Top 10 Netflix México: no me gusta, por que solo de netflix?"
- L5 User: "sí, avanza con la construcción"
- L6 Evidence 2026-10-21: TMDB key OK (trending/all/week). Streaming Availability key OK; MX services: netflix, prime, disney, hbo, apple, paramount, mubi, curiosity, plutotv, tubi, crunchyroll, zee5. OMDb key OK. AniList returns 403 "temporarily disabled due to severe stability issues". Jikan API times out (docs site up). Kitsu trending OK (~0.5 s).
- L7 User: "ahce falta agregar filtros, me gusta mas la idea de tener la copiones dispnibles, tmbien ver princpalmente lo actual, es decir lo del ano en curso / tambien eta app sera base central de todo asi que es impoorante que sea com oque lo pincipal que este aclncaro"
- L8 User: "tambien necsitamos un apartado de seres coreanas y/o asiaticas / elijo A"

- L9 User: "hay que mejjorar 100% el ui de la aplicacin por que es demasiaso gnerica y mala, los filtros son demasiasdo rudimentarios tambien"
- L10 User: "sí, avanza con ese diseño, tambien veo demasiadas pocas peliculas, tampoco esta coenctados lso demas servicios que si tenemos"
- L11 Analysis: rows used one TMDB page; Streaming Availability 30/day cap gated which titles appear. TMDB MX provider ids: Netflix 8, Prime 119, Disney 337, HBO Max 1899, Paramount Plus 531, Apple TV 350, Crunchyroll 283.
