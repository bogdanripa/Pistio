# Store listing notes (draft)

Metadata files: `fastlane/metadata/android/en-US` (Google Play, `fastlane supply` layout) and
`fastlane/metadata/ios/en-US` (App Store, `fastlane deliver` layout). URLs are placeholders until the
marketing site is live.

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
| Data | Collected | Linked to user | Purpose | Shared |
| --- | --- | --- | --- | --- |
| Precise location | Yes | Yes | App functionality (recording, navigation, friends you choose) | Only with friends the user picks |
| Name, email (Google sign-in) | Yes | Yes | Account | No |
| User content (map reports, landmarks) | Yes | Yes | App functionality | Shown to other users |
| Audio (voice commands) | Processed on device, not collected | – | – | No |
| Crash / diagnostics | No (none integrated yet) | – | – | – |
No tracking, no ads, no data sold. Data is encrypted in transit. Users can delete their account
(required by both stores: needs an in-app "Delete account" and a web URL before release).

## Still needed before release
- Privacy policy and support URLs (placeholders above).
- Screenshots: iPhone 6.9" (1320×2868) and 6.5", Play phone screenshots + 1024×500 feature graphic.
- Google OAuth consent screen published (currently Testing: only test users can sign in).
- A reviewer test account / demo mode note for App Review (Google sign-in only).
- In-app account deletion.
