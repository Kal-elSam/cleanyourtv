# sync-upstream
Objective: bring Gathin23/cleanyourtv changes into the fork, keeping every fork customization. Branch: sync-upstream.
Base: main cd539313. Merging upstream/main 572ce2cbe98b53654cea3d262ee8558a5872dfd1 (merge base 9b90086a).

## Specs
- S1: merge upstream/main into sync-upstream.
- S2: keep all fork customizations in launcher.
- S3: take upstream launcher improvements.
- S4: launcher and picks still build.

## Tasks
- [x] T1 (S1) fetch upstream, branch sync-upstream from main, `git merge --no-ff --no-commit upstream/main`
- [x] T2 (S2, S3) resolve the 4 conflicts: AndroidManifest.xml, AppAdapter.java, Config.java, config.xml
- [ ] T3 (S4) build launcher and picks (done by the test runner)
- [ ] T4 commit the merge (user decision)

## Log
- L1: user request "valida si hay algo que tengamos que bajar cosas del original"; approved plan: "dale".
- Manifest: kept both PACKAGE_USAGE_STATS (fork, sort_by_usage) and upstream WRITE_SECURE_SETTINGS + yandex ACCESS_TV_SOURCE.
- AppAdapter: upstream `isDocked(...)` dock count kept, fork's usage-order dock override (`usageRanks`) kept after it.
- Config.java: took upstream constructor/fields (many new keys) and re-added fork `sortByUsage` and `pinnedApp` parameters after `reorderButton` in the signature and the call.
- config.xml: took upstream new keys; same-default conflicts resolved to the fork's value: greeting_name "Familia Gómez", vpn_app com.windscribe.vpn, cinematic_home true, home_idle_clock_minutes 5. Upstream-only defaults (e.g. vpn_pill false, cinematic_dots/scrim/art) kept.
