# Google sign-in setup

Pistio accounts are Google accounts; there is no other sign-in. Both apps need OAuth clients from
a Google Cloud project you own. Nothing secret goes into the repository: client ids are read from
git-ignored files.

## 1. Google Cloud project

1. <https://console.cloud.google.com/> → create a project (e.g. "Pistio").
2. **APIs & Services → OAuth consent screen** (Google Auth Platform → Branding):
   - User type **External**, app name *Pistio*, support email, logo (`docs/brand/icon-512.png`).
   - Scopes: `openid`, `email`, `profile` only. These are not sensitive scopes, so you don't need Google's verification.
   - While the app is in **Testing**, add the testers' Google accounts. **Publish** the app before release.
   - Add the privacy policy and terms URLs before publishing.

## 2. OAuth clients (APIs & Services → Credentials → Create credentials → OAuth client ID)

| Client | Settings | Used as |
| --- | --- | --- |
| **Web application** | name "Pistio server"; no redirect URIs needed | `pistio.googleWebClientId` (Android) and `PISTIO_GOOGLE_WEB_CLIENT_ID` (iOS). It is the **audience** of every ID token, and the backend checks it |
| **Android** (debug) | package `app.pistio.android`, SHA-1 of the debug key | nothing to copy: Google matches package + signature |
| **Android** (release) | same package, SHA-1 of the upload key **and** of the Play app-signing key (Play Console → App integrity) | — |
| **iOS** | bundle id `app.pistio.ios` (+ App Store id and Team id once you have them) | `PISTIO_GOOGLE_IOS_CLIENT_ID` and its reversed form |

Debug SHA-1:

```sh
keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android -keypass android | grep SHA1
```

Each developer machine has its own debug keystore. Add one Android client per SHA-1, or share a debug keystore.

## 3. Put the ids in the builds

**Android**: in `local.properties` (git-ignored):

```properties
pistio.googleWebClientId=1234567890-xxxx.apps.googleusercontent.com
```

(or `-Ppistio.googleWebClientId=…`, or the `PISTIO_GOOGLE_WEB_CLIENT_ID` env var on CI). Use the **Web** client id here, not the Android one.

**iOS**: `cp Config/Secrets.xcconfig.example Config/Secrets.xcconfig` (git-ignored), fill in the three
values, then re-run `xcodegen generate`. The reversed client id is the iOS client id with its parts
reversed: `com.googleusercontent.apps.1234567890-xxxx`. It becomes the URL scheme that Google redirects back to.

Without these ids, **debug** builds show "Continue without Google (debug build)" and create a local
developer account. **Release** builds can't sign in.

## 4. Backend: always verify the token

The apps decode the ID token only to show your name and email (`shared/…/account/Account.kt`). That
decoding does **not** check the signature. Anything the server trusts must verify the token itself:

- signature against Google's keys (`https://www.googleapis.com/oauth2/v3/certs`), using a Google library
  such as `google-auth-library` or `GoogleIdTokenVerifier` on the JVM;
- `aud` = the **Web** client id, `iss` = `accounts.google.com` or `https://accounts.google.com`, `exp` in the future;
- identify the user by `sub` (the apps use `google:<sub>`), never by email.

Then the backend issues its own session. ID tokens expire after about an hour. The apps refresh them
silently: Credential Manager auto-select on Android, `restorePreviousSignIn` on iOS.

## 5. Watches

The Wear OS and Apple Watch apps don't sign in. They use the phone's account and only show `signedIn` from the phone.
