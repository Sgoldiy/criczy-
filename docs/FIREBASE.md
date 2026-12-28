# Firebase: fan community

The Community tab in Favourites uses Firebase Authentication (anonymous only) and Cloud
Firestore. The app also uses Realtime Database (ads, `docs/ADS.md`, and the install count), Crashlytics and Analytics (below).

## How it works

- Members pick a username; they sign in anonymously behind the scenes (no email, phone or password).
- One feed for all fans (`communities/all`) and one per followed team (`communities/team-<id>`).
  Teams that can be followed are capped at 5.
- Opinions (agree / disagree) and polls (2 to 4 options). One vote per post per member.
- One post per member per 24 hours, enforced by the rules through `users/{uid}.lastPostAt`.
- Match day: the first phone to open a team's feed creates "Who wins?" (from a day before a match until
  it ends) and "Player of the match?" (a day after) polls under fixed ids `match-<id>-win|pom-<community>`,
  authored as `criczy`. While the team's match is in play, a member who has used the daily post gets one
  extra post (`users/{uid}.lastMatchPostAt`, at most every 4 hours). The team's live or next match is
  shown at the top of its feed.
- Every post, vote and report has `expireAt` = 24 hours after the post. TTL deletes them; the app
  hides and deletes its copies at the same time.
- Posts already seen are kept in Room; opening a feed downloads only newer posts. The refresh
  button downloads the whole last 24 hours (updated vote counts, deleted posts).
- Report hides a post on the phone and counts a report; 5 reports hide it for everyone. Members accept the community rules (`Communities.RULES`) when joining. Block
  hides an author on the phone. A small word list rejects abusive usernames and posts.

## Console setup (project `criczy-17fe7`)

1. **Authentication** > Get started > Sign-in method > **Anonymous** > Enable > Save.
2. **Firestore Database** > Create database > Standard edition > location near users
   (e.g. `asia-south1`, cannot be changed later) > **Production mode** > Create.
3. **Firestore** > Rules: replace everything with `firebase/firestore.rules` from this repository > Publish.
   Publish again whenever that file changes.
4. **Firestore** > TTL (in Google Cloud console: Firestore > Time-to-live) > create three policies, all on
   field `expireAt`: collection group `posts`, `votes`, `reports`. Deletion happens within about a
   day of expiry; the app already hides expired posts.
5. Optional, for debug builds (`com.criczy.app.debug`): Project settings > Add app > Android with
   that package name, then download `google-services.json` again into `app/`. Until then debug
   builds show "Community unavailable"; release builds work.

`app/google-services.json` is git-ignored. Without it (CI, fresh clones) the Google Services plugin is
not applied and the app builds with the community unavailable.

Free (Spark) plan limits per day: 50,000 reads, 20,000 writes, 20,000 deletes.

## Crashlytics and account deletion

- Crashlytics: open Firebase Console → Crashlytics and enable it once. Only release builds send reports; the R8 mapping file uploads with each release build, so traces are readable.
- Account deletion needs the current `firebase/firestore.rules` (they allow a member to delete their own `usernames/{name}` and `users/{uid}`): paste and Publish them again.

## Install count and Analytics

- **Install count:** `stats/installs` in Realtime Database is one number that goes up by one when a new install is first
  opened (`InstallCounter`). Publish `firebase/database.rules.json` again (Realtime Database → Rules): the app may only
  add one, and cannot read the number. Then set the starting value by hand: Realtime Database → Data → add `stats` →
  `installs` = the total from Play Console. Users who already have the app are not counted when they update. A reinstall
  counts again, an install never opened does not, and someone determined could inflate it: Play Console has the true figure.
- **Analytics:** enable it once (Project settings → Integrations → Google Analytics) and download `google-services.json`
  again. Users in the last 30 minutes: Analytics → Realtime. New installs appear as `first_open`. It is off until consent
  is settled, and in Europe unless the user agreed (`UsageAnalytics`). Release builds only: debug has no Firebase client.
- **Play Console → Data safety:** add app interactions, device or other IDs, approximate location and diagnostics,
  collected for analytics.
