# Store listing notes (draft)

Metadata files: `fastlane/metadata/android/en-US` (Google Play, `fastlane supply` layout) and
`fastlane/metadata/ios/en-US` (App Store, `fastlane deliver` layout). Live URLs:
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
| Precise location | Yes | App functionality | Live location shared with friends; ski days (GPS tracks) backed up to the user's account once a day |
| Fitness (ski days: runs, speed, distance) | Yes | App functionality | Private backup of the Logbook, deleted with the day or the account |
| Other user content (map contributions, problem reports) | Yes | App functionality | Shown to other users after moderation |
| Audio (voice commands) | – | – | Processed on device, not collected |

Account deletion: More > Delete account (in-app) and the privacy page (web).

## Still needed before release
- Screenshots: iPhone 6.9" (1320×2868) and 6.5", Play phone screenshots + 1024×500 feature graphic.
- Google OAuth consent screen published (currently Testing: only test users can sign in).
- A reviewer test account / demo mode note for App Review (Google sign-in only).
