# Test accounts (build Mac only)

Sign-in features (sign out on all phones, delete account, live location, reports) need a real server
session. The developer sign-in is local only, and the store reviewer account is for the stores. So the
build Mac signs simulators and emulators in as **test accounts**.

- Server: `POST /api/auth/test { key, slot }` (server/testaccounts.js). Off (404) unless the server's
  `PISTIO_TEST_KEY` env is set (32+ characters). Rate-limited, the key is never logged.
- A slot is 1-16 lowercase letters or digits. Slot `a` is the user `google:pistio-test-a`, named "Test A".
  Real Google ids are digits only, so a test id can never be a real person's.
- Test accounts are a world of their own, like the store reviewers: their slope reports and ride shares
  never reach real skiers, they never earn founder badges, and their problem reports email nobody.
  Sign-out everywhere, backup and account deletion work like for anyone.
- The key lives in the server's env and in `~/.pistio/test-key` on the Mac. Never in this repo, a log or
  a message.

## Using it

Debug builds only (release builds don't have the code).

iPhone simulator:

```sh
xcrun simctl launch booted app.pistio.ios -testAccount a -testKey "$(cat ~/.pistio/test-key)"
```

XCUITest: `app.launchArguments += ["-testAccount", "a", "-testKey", key]`, with the key read from the
test runner's environment (`TEST_RUNNER_PISTIO_TEST_KEY`).

Android emulator:

```sh
adb shell am start -n app.pistio.android/.MainActivity \
  -e debug.pistio.test_slot a -e debug.pistio.test_key "$(cat ~/.pistio/test-key)"
```

Two devices on the same slot are the same account (for "sign out on all my phones"); two slots are two
people (make them friends with an invite link to test live location).
