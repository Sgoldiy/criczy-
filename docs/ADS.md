# Ads

Google AdMob, configured remotely from Firebase Realtime Database. Code: `app/src/main/kotlin/com/criczy/app/ads/`.
The table below is the current placement list. `docs/ads/ad-placements.pdf` predates the December 2026 placements (hero, sticky, replay, match summary).

## Where ads go, and where they never go

| Unit (`ads_config` key) | Format | Where | When |
|---|---|---|---|
| `native_home_hero` | Native, image or video: title row, then 213 × 120dp media (16:9, muted) beside the text; about 176dp | Top of Matches, above the tabs. While it is in view there is no top bar; scrolling the list up moves the ad away and reveals the bar in its place, scrolling back to the top brings the ad back. | Always, once loaded (the bar shows normally until then) |
| `native_home` | Native card: 120 × 120dp media beside the text; about 144dp | Matches → Upcoming and Results lists | After the 3rd match card, then every 8th |
| `native_news` | Native card | News list | After the 4th story, then every 6th |
| `native_match` | Native card | Match → Summary, after the key moments | Finished matches |
| `banner_sticky` | Anchored adaptive banner | Under the floating bottom bar (tablets: at the bottom, beside the rail), on the main screens listed in `screens` | Always; hidden on Favourites → Community |
| `banner_replay` | Adaptive banner | Under an opened "See shot" replay or over replay in the commentary | Live and finished matches; one replay is open at a time |
| `banner_match` | Inline adaptive banner, up to 250dp tall | End of the Scorecard and Analysis tabs; end of the Info tab | Scorecard, Analysis: finished matches. Info: always |
| `banner_browse` | Inline adaptive banner, up to 250dp tall | End of a series' Matches, Table and Stats tabs, team page, player page, all teams list | Always |
| `interstitial` | Full screen | Leaving a finished match (back to the previous screen) | Caps below |
| `rewarded` | Full screen, opt-in | More → Ads → "Hide ads for 24 hours" | Only when the user taps it |
| `app_open` | Full screen | Returning to the app after a long time away | Caps below; off by default |

At most one banner is on screen at a time: the five main screens have only the sticky banner (the Series list lost
its end-of-list banner for it), and detail screens have no sticky banner.

Rules every placement follows (AdMob native and banner policies): the "Ad" label, headline, AdChoices and the
MediaView are always shown and never covered (the Matches top bar takes its own space as the hero ad scrolls away,
it is never drawn over it); native media is at AdMob's minimum of 120dp (list cards 120 × 120dp, the hero 213 × 120dp; images are centre-cropped with `setImageScaleType`, which AdMob allows); ads keep a gap from buttons (a line with 8dp on each side between the bottom bar
and the sticky banner, 18dp between replay controls and the replay banner); a slot with no ad takes no space (banners in a page keep their place while loading, so nothing moves under a finger).

Never: the fan community, onboarding and the team picker, Search, Settings rows, the privacy policy, dialogs, widgets,
notifications or the pinned score. No full-screen ad on app launch, on exit, over a live match, or within 10 minutes
of opening the app from a notification, widget or link. (The owner chose, on 8 Dec 2026, to allow the sticky banner on
Matches → Live and replay banners in live matches.)

## Realtime Database: `ads_config`

Import `docs/ads/ads_config.json` (Realtime Database → ⋮ → Import JSON), then replace each `REPLACE_WITH_…` with the
unit id from AdMob. Changes reach phones within seconds while the app is open, and on the next launch otherwise (the
last configuration is kept on the phone, so ads start without waiting for the network).

Top level:

| Field | Type | Meaning |
|---|---|---|
| `enabled` | boolean | Master switch. `false` turns every ad off. |
| `test_device_ids` | list of strings | Phones that get test ads in release builds (the id is printed in Logcat by the AdMob SDK). |

Every unit object:

| Field | Type | Default | Meaning |
|---|---|---|---|
| `enabled` | boolean | false | This unit on or off. |
| `unit_id` | string | – | AdMob ad unit id, `ca-app-pub-…/…`. Anything else keeps the unit off. |

Extra fields, by unit:

| Field | Units | Default | Meaning |
|---|---|---|---|
| `first_position` | native | 3 (home), 4 (news) | The first ad goes after this many items. |
| `interval` | native | 8 (home), 6 (news) | Items between two ads (at least 2). |
| `refresh_minutes` | native | 5 (hero), 0 (others) | Coming back to the slot this long after its ad was seen loads a new ad; 0: only when it expires. |
| `min_interval_minutes` | interstitial, app_open | 4 | Minutes between two ads of the unit. Besides this, any two full-screen ads (rewarded included) are at least 4 minutes apart. |
| `daily_cap` | interstitial, app_open | 3 (interstitial), 1 (app open) | Ads of the unit per day. |
| `grace_hours` | interstitial, app_open | 24 (interstitial), 168 (app open) | No ad of the unit this soon after install. |
| `quiet_after_link_minutes` | interstitial, app_open | 10 | No ad of the unit this soon after opening the app from a notification, widget or link. |
| `min_away_minutes` | app_open | 30 | Minutes the app must have been in the background. |
| `reward_hours` | rewarded | 24 | Hours without banners, interstitials and app open ads after watching (1–72). Native ads stay. |
| `screens` | banner_sticky | all five | Main screens with the sticky banner: any of `home`, `series`, `news`, `favourites`, `more`. |

Security rules: `firebase/database.rules.json` (anyone can read `ads_config`, nobody can write from the app). Paste
them into Realtime Database → Rules and publish.

Debug builds always use Google's test unit ids, whatever the database says, so nobody taps a real ad during development.
Without Firebase (debug builds have no Firebase client), debug builds show test ads with the defaults.

## Show rate, match rate and smoothness

- **Show rate** (impressions ÷ loaded ads) is kept high by never loading an ad before something can show it
  (`AdInventory.kt`). Native ads: one request per unit at a time, no spares; an ad whose slot scrolled away goes to the
  unit's next slot. Banners: one view per unit and width, kept while its screen is away; a new ad is requested only when
  the last was seen and is a minute old, or expired. The interstitial loads when a finished match opens; the rewarded ad
  when the user taps "Hide ads"; the app open ad when the app goes to the background, only if a later return could show
  it (its show rate stays low: most returns are sooner or later than its window). Ads are thrown away before they expire
  (55 minutes; app open: 4 hours).
- **After "no ad"** a unit waits 1, 2, 4, 8, then 15 minutes before asking again; native slots and banners on screen fill themselves then.
- **Match rate** (loaded ÷ requested) depends on how many advertisers bid for each request, which no code controls. In
  AdMob: `app-ads.txt` verified, app status "Ready", no high eCPM floors, video and interactive ad types on, few blocked
  categories, Google-optimised banner refresh, and mediation bidding (Meta and InMobi bid on both native and banners).
  Each network is set up in the console and its adapter added to the app.
- **No lag**: the SDK starts on a background thread after consent; `OPTIMIZE_INITIALIZATION` and `OPTIMIZE_AD_LOADING`
  move its work off the main thread; slots take no space until an ad has loaded, so lists never jump.

## Consent

Google's User Messaging Platform runs once the user is past onboarding. Where required (EEA, UK, US states with privacy
laws) it shows Google's consent form; ads are requested only once it allows. If it cannot be settled (a first launch offline), it is tried again each time the app comes to the front. More → Ads → "Ad privacy choices" appears
where the law requires a way to change the choice. Create the GDPR and US state messages in AdMob → Privacy & messaging.

## Release checklist

1. AdMob: add the app, create the units (native ×4, one of them "image and video" for `native_home_hero`; banner ×4; interstitial, rewarded, app open), and the GDPR and US
   state messages.
2. AdMob → Blocking controls: block gambling, betting and real-money gaming categories; maximum ad content rating T.
3. `admob.properties` in the project root (never committed): `admob.appId=ca-app-pub-…~…`. Without it, builds carry
   Google's sample app id and show only test ads.
4. Firebase: create the Realtime Database, publish `firebase/database.rules.json`, import `docs/ads/ads_config.json`
   and fill in the unit ids. Download `google-services.json` again afterwards, so it contains the database URL.
5. `app-ads.txt` at the root of the website in the Play listing: the line AdMob shows under Apps → app-ads.txt. For
   GitHub Pages the root is `https://sgoldiy.github.io/app-ads.txt`, served only by a repository named
   `sgoldiy.github.io`, not by this one (missing on 28 Dec 2026).
6. Play Console: "Contains ads" Yes; Advertising ID declaration (used for advertising); Data safety: device or other
   IDs, approximate location and app interactions, collected and shared for advertising, analytics and fraud
   prevention; target audience 13+.
7. Never tap your own ads in a release build; add your phone to `test_device_ids`.
