# What Pistio borrows from Life360 (and what it doesn't)

Life360 is the reference for "where is my group?": families share their location inside a **Circle**
and see everyone on one map. Pistio's group features follow its proven patterns, adapted to a ski day.

## How Life360 works

- **Circles.** A private group (family, friends) whose members see each other on a map. It is capped at
  99 members, and 10 or fewer is recommended. People can be in several Circles.
- **Joining.** You invite people with *Add a person → Send code*, which shares a code through any
  messaging app. The invitee installs the app, creates an account and enters the code under
  *Join a Circle*. Codes expire after **72 hours**.
- **Temporary circles.** Circles for an event or trip that end on their own.
- **Member status.** Each member shows their last known place and battery level. When updates stop,
  the location and battery freeze at the last reading. The member then shows a grey status: "No network
  or phone off", "Location permissions off", "Phone is out of battery", or **"Location sharing paused"**.
  "Paused" is a deliberate choice; the others are failures.
- **Pause sharing.** Settings → Location Sharing → off. The Circle sees "paused", not silence.
- **Places.** Geofences ("Home", "School") with arrival and departure alerts. The free tier includes 2
  places.
- Also: SOS, crash detection, driving reports, and Bubbles (share an approximate area for a while).

## What Pistio does with it

| Life360 | Pistio |
| --- | --- |
| Circle + invite code, accepted by the invitee | **Invite link, and you're friends straight away.** The sender shares a link (`https://pistio.app/i/…`). Whoever opens it becomes their friend at once and joins the sender's group, with no code to type and no request to accept. Sending the link is the sender's consent, and opening it is the invitee's. The invitee is then asked once whether to share their location. |
| Codes expire after 72 h | Links last **7 days** (long enough to plan a trip), or until the group ends, whichever is sooner. |
| Temporary circles | **Trip groups** can be "just for today" and end at midnight. Friends stay friends afterwards. |
| "No network or phone off" | **"Last seen 11 minutes ago on red 53, Lupului"** after 3 minutes without updates, announced after 10 (`RegroupStatus.LAST_SEEN`). |
| Battery at last update | Shown in the friends list and group card. When someone goes quiet with low battery, Pistio says so: "…Battery was at 6%." |
| "Location sharing paused" ≠ failure | `RegroupStatus.PAUSED`: shown as "location paused" and never raised as a worry. Pausing is the existing "Share my live location" switch. |
| Places + arrival alerts | The meeting point plays this role: "Ana is here", "Everyone's here". Saved places (the hut, the car) could come later. |
| One map for everyone | Already there: Meet Up and Regroup show everyone and their way to the meeting point. |
| SOS, crash detection | Not yet. A "fall + no movement" alert is a natural next step on a mountain. It needs care to avoid false alarms. |

## Ski-specific additions

- **Your own names for lifts and slopes.** A group may call the yellow-bubble chair "N1". Nicknames are
  personal or shared with a trip group. They are understood in voice requests ("take me to N1") and
  spoken in guidance ("Take N1, the Fortini chairlift, on your left"). They can be taught by voice: "call
  this lift N1", "N1 is the Fortini chair for the group", "N1 înseamnă telescaunul Fortini".
- **English and Romanian** for everything spoken: guidance, regroup, and voice replies.

## What the backend must add

- **The inviter's side:** "Bogdan opened your invite" (`SocialGraph.inviteeJoined`), so friendship is
  mutual on both phones.
- **Signed invites:** the link payload is readable and unsigned today. The server should sign it, or swap
  it for a short code it can revoke.
- **Domain verification**, so `https://pistio.app/i/…` opens the app:
  - Android: `/.well-known/assetlinks.json` (the intent filter already has `autoVerify`).
  - iOS: `apple-app-site-association`, plus the Associated Domains capability (`applinks:pistio.app`). This needs a team and provisioning profile, so it isn't in `project.yml` yet.
- **Fallback page:** the web page at the link should offer the store and also try `pistio://invite/…`.
- **Group nickname sync:** group nicknames are stored on the phone that created them for now.

## Sources

- [Life360: Join a Circle](https://support.life360.com/hc/en-us/articles/23053441527319-Join-a-Circle)
- [Life360: Add a new member to my Circle](https://support.life360.com/hc/en-us/articles/23053409850647-Add-a-New-Member-to-My-Circle)
- [Life360: Temporary circles](https://www.life360.com/features/temporary-circles)
- [Life360: Members control](https://www.life360.com/en-gb/trust-safety/members-control)
- [Life360: Troubleshooting battery levels](https://support.life360.com/hc/en-us/articles/23053680910487-Troubleshooting-Battery-Levels)
- [Life360 on the App Store](https://apps.apple.com/us/app/-/id384830320)
- [Third-party guide: "No network or phone off"](https://www.imobie.com/location-change/life360-no-network-phone-off.htm) (secondary source)
- [Alphr: How to join a Circle in Life360](https://www.alphr.com/life360-join-a-circle/) (secondary source)
