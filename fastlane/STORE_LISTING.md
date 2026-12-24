# Store listing notes (draft)

Metadata files: `fastlane/metadata/android/en-US` (Google Play, `fastlane supply` layout) and
`fastlane/metadata/ios/en-US` (App Store, `fastlane deliver` layout). Live URLs:
- Romanian: App Store text in `fastlane/metadata/ios/ro`, linking to the English pages (the site is English only). Google Play has
  none yet: any listing change restarts Google's first review, so it waits until that is approved.
- Marketing: https://pistioapp.com/
- Privacy policy: https://pistioapp.com/privacy.html (Play: App content > Privacy policy)
- Support: https://pistioapp.com/support.html, email support@pistioapp.com (both stores)
- Terms: https://pistioapp.com/terms.html

## Categories and ratings
- App Store: primary **Sports**, secondary **Navigation**. Age rating 4+ (no objectionable content;
  user reports are moderated text only, no chat).
- Google Play: category **Sports**, content rating questionnaire: no violence, no gambling,
  users can share location with friends they choose ("Shares location" = yes), no open user chat.

## Location: background use
**iOS (App Review notes):** Pistio records a ski day the user starts, and gives turn-by-turn voice
guidance on a route the user chooses. Skiers keep the phone in a pocket, so recording and guidance must
continue with the screen locked (UIBackgroundModes: location, audio). If the user turns on optional
ski-day reminders, Pistio uses region monitoring (geofences around ski areas, "Always" permission) to
remind them to start recording when they arrive. Recording is always shown with a Live Activity.

**Google Play (Location permissions declaration, ACCESS_BACKGROUND_LOCATION):** Recording and
navigation run in a foreground service (type `location`) that the user starts, with a persistent
notification; that part needs no background permission. Background location is requested only for the
optional **ski-day reminders** (More > Reminders): Pistio notices when the user arrives at a ski area
with the app closed and reminds them to start recording. It is off by default and requested in context
with an explanation. Video for the declaration: More > Reminders → turn on → permission prompt → arrive
at a ski area → reminder notification. If Play rejects this, ship without reminders on Android first.

## Privacy (App Store "App Privacy" / Play "Data safety")
No tracking, no ads, no third-party analytics, no data sold. Data is encrypted in transit.

| Data | Linked to user | Purpose | Notes |
| --- | --- | --- | --- |
| Name | Yes | App functionality, account | From Google sign-in |
| Email address | Yes | Account | From Google sign-in |
| User ID | Yes | Account | Google account id |
| Precise location | Yes | App functionality | Live location shared with friends; ski days (GPS tracks) backed up to the user's account once a day; from build 51, stretches skied where the map has no slope, to add missing ones (on by default, said in the app first, can be switched off) |
| Fitness (ski days: runs, speed, distance) | Yes | App functionality | Private backup of the Logbook, deleted with the day or the account. Speed per slope colour, only if "Count my pace in the median" is on (off by default): same type and purpose, optional |
| Other user content (map contributions, problem reports) | Yes | App functionality | Shown to other users after moderation |
| Messages (one-tap and typed, 1:1 with friends and group members) | Yes | App functionality | Apple: "Emails or Text Messages"; Play: Messages > "Other in-app messages". Kept 14 days; reported ones up to 12 months |
| Audio (voice commands) | – | – | Processed on device, not collected |

Account deletion: More > Delete account (in-app) and the privacy page (web).

## Typed messages (user-generated content), from the build with the new friend card
- App Store 1.2 and Play's UGC policy: rules agreed before the first typed message ("Keep it friendly"), a word filter on
  the server, "Report or block" on every person's card, unblock at the end of the Friends tab, contact on the support page. Reports
  reach us by email (ADMIN_NOTIFY_TO, else TESTFLIGHT_NOTIFY_TO); read and close them with `/api/message-reports/:id` (server/moderation.js).
- App Store Connect: add the Messages row to App Privacy, and answer the age rating questionnaire again (Messaging and
  Chat: yes). Play Console: Data safety (Other in-app messages) and the content rating questionnaire (users can interact).
- Review notes: "Friends can send each other short typed messages. Open a friend (Friends tab > Elena), Write your own.
  Report or block is at the bottom of the same card."

## Still needed before release
- Screenshots: iPhone 6.9" (1320×2868) and 6.5", Play phone screenshots + 1024×500 feature graphic.
- Google OAuth consent screen published (currently Testing: only test users can sign in).
- A reviewer test account / demo mode note for App Review (Google sign-in only).
