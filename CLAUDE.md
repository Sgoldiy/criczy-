# Criczy: working notes for Claude

Read this before exploring. It records what is already known so it does not need to be rediscovered. Deeper detail is in `docs/`; open those only when the task needs them.

## What this is

Android cricket app (Kotlin, Jetpack Compose, Material 3) that replaces the owner's older app, Cricpeak (`Sgoldiy/CRICSCORE`, package `com.cricpeak.scorelive`). Do not modify that repository. Its audit is in `docs/CRICPEAK_AUDIT.md`; there is no need to read its code again.

Status: feature-complete for v1.0.0 plus the fan community, match-day features, team picker, pinned live score, batting control and three home screen widgets; 207 test runs, 194 passing and 13 skipped (the gated store renders and live API checks; core:data tests run for debug and release), lint clean, release APK and AAB build. Run on the Pixel_10_Pro emulator (debug build, test ads) on 8 Dec 2026; never on a real device.

## Decisions already made by the owner (do not re-ask)

- Data source stays the cricket.com.au API, kept behind `CricketRemoteDataSource` so it can be swapped.
- AI (Gemini) is deferred. Ads are in (AdMob, owner's request, 18 Nov 2026): native, banner, interstitial, rewarded (opt-in "hide ads", no locks) and app open, configured from Firebase Realtime Database; see `docs/ADS.md`.
- Firebase is used for the fan community (anonymous Auth + Firestore), the ad configuration (Realtime Database `ads_config`, read-only) and crash reports (Crashlytics, release builds only, owner's request 18 Nov 2026; its Gradle plugin is applied with google-services, only when `app/google-services.json` exists). Analytics (automatic events only, off until consent: `stats/UsageAnalytics`) and an install total (`stats/installs`, `stats/InstallCounter`) were added on 28 Dec 2026 at the owner's request; no Messaging. Design and console setup: `docs/FIREBASE.md`, `docs/ADS.md`.
- No premium purchases.
- App name is Criczy, application id `com.criczy.app` (renamed from `app.criczy` on 18 Nov 2026, before any Play upload; packages and source folders match it). Never change it again once published.

## Layout

```
app/            Compose UI. feature/<name>/ holds ViewModel + Route + Screen in one file.
                navigation/, notifications/, widget/, ui/components, ui/theme, di/AppContainer.kt
core/data       Room (favourites, seen players, alert state), DataStore, repositories,
                Loadable + pollingFlow, RefreshPolicy, AlertPlanner
core/network    CricketAuApi (Retrofit), dto/Dtos.kt, mapper/Mappers.kt, CricketHttp (offline cache)
core/analytics  InningsAnalytics, WagonWheel, PitchMap, Leaderboards (pure functions)
core/model      domain types
```

Dependency direction: `app → core:data → core:network, core:analytics → core:model`. Manual DI in `AppContainer`; no Hilt.

## Commands

```bash
./gradlew test                     # all 207 test runs
./gradlew :app:testDebugUnitTest   # UI tests only; screenshots go to app/build/screenshots
./gradlew :app:lintDebug
./gradlew :app:assembleDebug :app:assembleRelease :app:bundleRelease
./gradlew :core:network:test -PliveApi=true --tests '*LiveApiContractTest*'   # hits the real API
```

To see a screen, run the UI tests and open the PNG with the Read tool. That is the only way to view the UI here: there is no emulator (no KVM).

## Environment setup in a fresh cloud session

The container is temporary, so the SDK must be reinstalled each session.

1. Network: the environment must allow `dl.google.com` (Android SDK and all AndroidX/AGP artifacts), `gcp.mirrors.maven.org` (large Maven Central files, needed by Robolectric) and `apiv2.cricket.com.au` (only for live API tests). The "Cricket app" environment already has these.
2. Install the SDK (about 3 minutes):

```bash
export ANDROID_HOME=/home/user/android-sdk
mkdir -p $ANDROID_HOME/cmdline-tools && cd /tmp
curl -sSo clt.zip https://dl.google.com/android/repository/commandlinetools-linux-13114758_latest.zip
unzip -q clt.zip -d $ANDROID_HOME/cmdline-tools && mv $ANDROID_HOME/cmdline-tools/cmdline-tools $ANDROID_HOME/cmdline-tools/latest
yes | $ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager --licenses >/dev/null
$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager "platforms;android-36" "build-tools;36.0.0" "build-tools;35.0.0" "platform-tools"
```

3. In the repository: `echo "sdk.dir=/home/user/android-sdk" > local.properties` (git-ignored).

## Gotchas that cost time before

- Maven Central sometimes answers HTTP 429 during a cold build. Wait 45 seconds and rerun; do not change repositories. `org.gradle.parallel` is off for this reason.
- Versions are pinned to a set verified here (AGP 8.11.1, Kotlin 2.2.0, KSP 2.2.0-2.0.2, Compose BOM 2025.07.00, Gradle 8.14.3). Much newer ones exist (AGP 9, Kotlin 2.4). Do not upgrade as a side effect of another task.
- Robolectric 4.15.1 supports up to SDK 35, so tests run with `sdk=35` (`app/src/test/resources/robolectric.properties`) while the app compiles against 36.
- Unit tests are disabled for the release variant on purpose (they need the debug-only test activity).
- `java.time` works on API 24–25 only because core library desugaring is enabled in `app` and `core:data`. Keep it.
- `core:data` exposes Room and DataStore with `api(...)`; `app` needs their types.
- Roborazzi only writes screenshots because `roborazzi.test.record=true` is set in `gradle.properties`.
- In UI tests, tabs and filter chips in scrolling rows need `performScrollTo()` before `performClick()`, and items below the fold of a lazy list need `performScrollToNode`.
- The search test (`search finds teams…`) can time out waiting for recent form when the whole suite runs under load; rerun it alone before suspecting a regression.
- A tap that is sometimes lost in a UI test (seen on search results) is fixed by `performSemanticsAction(SemanticsActions.OnClick)` instead of `performClick()`.
- Rows with `semantics(mergeDescendants = true) { contentDescription = … }` are found by content description, not by their inner text.
- Commentary feed: the mobile feed has no ball ids and a ball re-bowled after a wide repeats its ball number, so list keys must not use either. A fixture can appear in two buckets at once; the mapper keeps the first.
- Live events come from the newest ball in the commentary feed (`detectBallEvent`), falling back to score changes for matches without commentary. In tests with the paused clock (`mainClock.autoAdvance = false`), a state change needs `waitForIdle()` plus `advanceTimeByFrame()` before `advanceTimeBy`.
- Status bar and navigation bar icons follow the app's theme setting (`SystemBarIcons` in `CriczyTheme`), not the system's: `enableEdgeToEdge()` alone would draw a dark clock on the dark theme when the phone is in light mode.
- Every top bar title goes through `AppTitle` (white then accent, CRIC·ZY style; titles render in capitals, so tests must match capitals). The phone bottom bar is the custom `FloatingBottomBar` in `CriczyNavHost`; tablets keep the `NavigationRail`.
- Commentary: each ball ends with a "See shot · FOUR" link; tapping it opens one ball at a time with `BallGround` replaying it (zoomed on the pitch from the bowler's hand, bounce from `bounceFraction(length)`, line from `lineOffset(line)`, then the camera pulls back for the shot). Drawn from behind the bowler: batter at the top, a right-hander's off side on the left; `shotEnd` turns the provider's behind-the-batter frame 180°. `ballStory` gives the label; dot balls never draw an arrow.
- Over rows ("END OF OVER n", or "OVER n · IN PROGRESS" live) show the over's balls as chips and open `OverReplayPanel` in the same one-at-a-time accordion as balls: each ball plays in `BallGround` for `replayMillis(ball)` + 650 ms, then `OverGround` shows the over's shots numbered in bowling order. The owner removed the over pitch map; do not add it back.
- Commentary feed (`CommentaryFeed`): filters All/Wickets/Boundaries (`CommentaryFilter`); `commentaryLines` splits "OUT! Bowler to Batter. …" into a heading and description using the scorecard names (all fixture messages match). A LazyColumn keeps its place by key, so a ball added above the first visible item stays off-screen: the feed checks "was at top" with `Snapshot.withoutReadObservation` when the newest ball changes and scrolls up, otherwise shows the "New ball" button. Earlier overs load on reaching the end, once per page (a failed page is not retried automatically).
- Player photos go through `PlayerPhoto` / `Badge(photo = true)`: headshots are cut-outs with the head high in the frame, so the loaded image is cropped from the top and zoomed by `PHOTO_ZOOM` (initials are never zoomed). The headshot host `static-files.cricket-australia.pulselive.com` is not allowed from the sandbox (the owner declined adding it), so photo framing can only be checked on a device.
- Match summary: key moments and recent overs call `openInCommentary(key)` in `MatchScreen`, which sets `commentaryFocus`; `CommentaryFeed` opens that row and scrolls to `feedIndexOf(key)`. "More from" the series comes from `MatchViewModel.seriesMatches` (`moreFromSeries`: live, then next, then recent) and opens matches through `MatchActions.onMatch`. Squads are a role-grouped grid (`squadGroups`) with a team switch.
- Main screens share the home board through `MatchRepository.latestBoard()` (loads once if home has not) and the pure helpers in `ui/BoardInsights.kt` (`seriesInPlay`, `seriesActivity`, `followedMatches`, `favouriteStatus`, `suggestedTeams`). News stories carry team, series and match ids, which drive the News Following filter. The test data's series list and board share no series, so series-card activity is tested by rendering `SeriesListScreen` directly.
- Top-level screens draw behind the floating bottom bar: the NavHost provides its height as `LocalBottomBarInset`, and each top-level list adds `bottomBarPadding()` / `listPaddingAboveBar()` at the end. A new top-level screen must do the same or its last item hides under the bar.
- One-line names that may not fit (top bar titles, match card team and series names) use `Modifier.scrollingText()` (a marquee) instead of an ellipsis.
- Images use `AppContainer.imageHttpClient` (no JSON headers, 16 downloads per host) and Coil's own memory and disk caches, not the API client; `Badge` uses `AsyncImage` with an `onState` flag, not `SubcomposeAsyncImage`.
- Player recent form (`PlayerRepository.recentForm`, `playerMatchForm`) reads the scorecards of the last finished matches of the team the player was last seen with; unknown team means no form section.
- Fan community (`feature/community`, `core/data/Community.kt`, `community/FirestoreCommunityBackend.kt`): username only, one feed per followed team (max 5, enforced in `FavouritesRepository.toggle`) plus All fans, opinions and polls, one post per 24 h, everything expires after 24 h. Match polls (`MatchPolls`) and match posts are described in `docs/FIREBASE.md`. Security rules live in `firebase/firestore.rules` and must be pasted into the console after any change. Tests use `UnavailableCommunityBackend` (UI) or `FakeCommunityBackend` (data); Robolectric never touches Firebase.
- The Google Services plugin is applied only when `app/google-services.json` exists (CI builds without it), and is skipped for debug while the file has no `com.criczy.app.debug` client. A worktree needs the file copied in by hand.
- Community accounts can be deleted in the app (Community → ⋮ → Delete my community account: `CommunityRepository.deleteAccount` removes this phone's known posts, `usernames/{name}`, `users/{uid}` and the anonymous Auth user) and on the web (`docs/DELETE_ACCOUNT.md`, published as `delete-account.html`), as Play requires. The Firestore rules allow those two deletes; republish them after changes.
- Claiming a username (`FirestoreCommunityBackend.claimUsername`): only `UsernameTakenException` means taken; a rules refusal (PERMISSION_DENIED) is logged under tag `CriczyCommunity`, sent to Crashlytics and shown as a refusal. An account whose `users/{uid}` already has a name keeps it. Debug builds need a `com.criczy.app.debug` app in Firebase for the community.
- Firestore rules: write lookup paths one segment per variable (`/databases/$(database)/documents/users/$(me())`). A helper taking "users/abc" as one string (`$(path)` or `path(...)`) resolved to nothing on the real server and refused every claim, post, vote and report.
- The replay ground is capped by `groundMaxWidth()` (480dp or half the screen height): `widthIn` must come before `fillMaxWidth`, or the full width wins.
- Ads (`ads/`): `GoogleAds` behind `AdsBackend` (`NoAds` in tests, `PreviewAds` draws labelled placeholders for placement screenshots in `AdsTest`), provided as `LocalAds`. Each unit has its own object in Realtime Database `ads_config` (`parseAdsConfig`, cached on the phone); all caps live in the pure `AdsPolicy`. Debug builds always use Google's test unit ids; the AdMob app id `ca-app-pub-7921165534033941~5722130656` is the default in `app/build.gradle.kts` (git-ignored `admob.properties` can override it). Loading rules are in `AdInventory.kt` (`NativePool`: one request per unit, no spares; `BannerHandle`: one kept view per unit and width that moves between slots); do not add preloading, it is what sank the show rate. Leaving a finished match is heard through the `MatchExit` view model: the composition is disposed before the back stack entry's ON_DESTROY, so an observer there never fires. The app open ad is decided after `onActivityResumed`, not on process start: `onNewIntent` (a notification or widget link) arrives after `onStart`, so deciding earlier puts the ad over the match the user tapped. Slots with no ad take no space; never place ads in the community, Search, widgets or notifications (live matches are allowed since 8 Dec 2026: sticky banner on Matches → Live, replay banners). Placement table: `docs/ADS.md` (the PDF is older). Matches has a hero native ad (`HeroAd.kt`): no top bar while it is in view, `HeroCollapse` (nested scroll on the pager, inside pull-to-refresh) reveals the bar as the ad scrolls away; the bar must never overlap the ad. The sticky banner (`StickyBanner`, in the NavHost bottom bar) is one banner for all five tabs; a screen hides it with `HideStickyBanner`.
- Widgets (`widget/`): Score (3×1), Live score (4×2) and Match centre (4×3) share one `WidgetData` snapshot: the pinned match first, then `pickWidgetMatch`. They update from `MatchAlertWorker` (15 min), the refresh button (`RefreshWidgetsAction`) and every 30 s while a match is pinned (`Widgets.onPinnedDetail`). Widgets tint white shapes with SRC_ATOP, so a translucent fill turns white: blend it with `over()`, never `copy(alpha)`. Each widget lays out by `LocalSize` (`SizeMode.Responsive`); `WidgetsTest` renders them through `GlanceRemoteViews` to `app/build/screenshots/widgets`, and the picker previews (`drawable-nodpi/widget_preview_*.webp`) are its `preview-*.png` (invented teams) saved as WebP.
- Onboarding ends with `TeamPickerRoute` (up to 5 teams, saved as favourites). Pinning a live match (`LiveScoreService`, pin icon on the match screen) is a `specialUse` foreground service: the Play Console needs a foreground-service declaration for it before release.
- A UI test that waits on a view model's Room write must pump the main looper inside `waitUntil` (`Thread.sleep(20); shadowOf(mainLooper).idle()`); a plain `waitUntil { done }` hangs.
- Emulator on the owner's Mac: if it cannot resolve hosts (ads fail with "Unable to resolve host", scores never load), restart it with `emulator -avd Pixel_10_Pro -dns-server 8.8.8.8,1.1.1.1`; use Android Studio's JBR as `JAVA_HOME` for Gradle. Test ads open Google's "native ad validator" popup; that is expected.
- Nothing may float over an ad: the commentary "New ball" button takes its own row above the feed for this reason. Native ads are compact, at AdMob's minimum media size: list cards (`ad_native_card.xml`) 120 × 120dp media beside the text (about 144dp), the hero (`ad_native_hero.xml`) 213 × 120dp media beside the text (about 176dp).
- CI: `.github/workflows/checks.yml` runs tests, lint and a release build on every push and keeps the APK as the `criczy-release-apk` artifact.
- Pushing needs the Claude GitHub App to have write access to `Sgoldiy/criczy-`. A 403 on push is a permission problem for the owner to fix, not something to retry.

## API facts (full detail in `docs/API.md`)

Base `https://apiv2.cricket.com.au/`, no key. Working endpoints: `mobile/views/fixtures` (three counts required, max 100; optional `CompetitionId`, `TeamId`), `mobile/views/scorecard`, `mobile/views/comments` (about 10 overs per page), `web/views/comments` (`OverLimit` up to 50, page with `LastOverNumber`), `mobile/views/standings`, `web/competitions?Limit=`, `web/teams`, `web/players?PlayerIds=`, `mobile/news?Region=&Limit=`, `mobile/views/home?Region=`, `mobile/views/highlights` (needs both `FixtureId` and `CompetitionId`).

Confirmed absent, do not probe again: rankings, career statistics, stat leaders, player name search, squads outside a match, venues, head-to-head.

Quirks: identifiers such as `BackOfALength` are turned into words by `humanise` (a one-letter word like "A" is split too, which `bounceFraction` relies on); `GameType` is often blank on upcoming fixtures (format falls back to the competition); shot angle 0 with distance 0 means untracked; shot angles are ground coordinates with 270° straight and 0° square leg for a right-hander; dates of birth come in two formats.

Captured real responses for tests live in `core/network/src/test/resources/fixtures` and are reused by `core:data` and `app` tests.

## Conventions

- Every screen: `XRoute` (wires the view model) and a stateless `XScreen(state, callbacks)`.
- Loading state is `Loadable<T>`; use `Refreshable` in view models and `WhileUiVisible` for `stateIn` so nothing polls off-screen.
- Scores are written runs-first: `143/5`, `339`, `295/9d`.
- Team, competition and player images go through `Badge`, which falls back to a coloured disc.
- New endpoint: add to `CricketAuApi`, DTO with defaults on every field, mapper, a function on `CricketRemoteDataSource`, and a fixture-backed test.
- Kotlin warnings are errors in the pure-Kotlin modules.
- The launcher icon (a bowled ball: amber C, off stump knocked back, bails flying) is vector only and generated by `python3 docs/store/make_icon.py`, which writes `ic_launcher_foreground/background/monochrome.xml`, `ic_stat_criczy.xml` and `docs/store/icon.svg`: edit the script, not the XML. `docs/store/icon-512.png` (the Play listing icon) is rendered from `icon.svg` by `make_store_images.js`.
- Onboarding illustrations use invented teams (Lions, Hawks) on purpose; never put real teams or results in intro art.
- Play Store images: `./gradlew :app:testDebugUnitTest -Pstore=true --tests '*StoreScreenshotsTest*'` renders the screens at 560dpi with the fixtures rewritten to India v Australia (`storeData`), the 7" and 10" tablet screens at xhdpi, and the launcher icon as Android draws it (`icon-*.png`); then `node docs/store/make_store_images.js` writes the six 1080×1920 phone screenshots (one continuous background across the set, zoomed callouts measured on a 1078 px wide render), four landscape screenshots per tablet size (`play/tablet-7in`, `play/tablet-10in`), the 1024×500 feature graphic and `icon-512.png`. Listing text with Play's limits checked: `docs/store/LISTING.md`. The public site (landing page and privacy policy) is `docs/store/make_site.py`, deployed by `.github/workflows/pages.yml` from `main`; it refuses to publish while the policy lacks a support email.
- Never commit keys, `keystore.properties`, `google-services.json`, APKs or AABs.

## Open items

What to build next, in order, with the API fields each idea uses: `docs/ROADMAP.md` (start at "Suggested order"). The November 2026 polish session (commentary replays, match centre, main screens) is merged to `main`.

1. Test the release build on a real device (never done).
2. Release builds are debug-signed until the owner adds `keystore.properties` (`docs/RELEASE.md`).
3. Data licensing: the API, logos and photos belong to Cricket Australia; unresolved Google Play risk.
4. The repository is public; the owner originally wanted it private.
5. Deferred: AI. Blocked by the data source: rankings, career statistics. Ads need the owner's AdMob account, unit ids in Realtime Database (app id is set; `docs/ADS.md`, release checklist).
6. Possible follow-ups: cache tournament leaderboards in Room; split `feature/*` into Gradle modules; upgrade to AGP 9.
7. Store listing is ready (`docs/store/LISTING.md`, `docs/store/play/`). Support email: mvsgondaliya@gmail.com (policy, delete-account page, listing). Waiting on the owner: turning on GitHub Pages (Settings → Pages → Source: GitHub Actions) so `.github/workflows/pages.yml` publishes `https://sgoldiy.github.io/criczy-/privacy.html`.

## Working efficiently

- Keep this file current: when a decision is made or a gotcha is found, add one line here in the same commit.
- Prefer targeted test runs (`--tests '*Name*'`) while iterating, and the full suite once before committing.
- Do not re-audit Cricpeak, re-probe the API or re-verify library versions unless the task is about that.
