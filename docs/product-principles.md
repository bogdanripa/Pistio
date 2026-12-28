# Pistio product principles

Living version (with comments): https://claude.ai/artifact/LyXwA4iKfbYtAQU5T5TijR. This file is the copy every build follows; update both together. Look and feel: `docs/design-system.md`.

Pistio stands on eleven words. Every feature, screen and notification has to live up to all of them.

| Keyword | In one line |
| --- | --- |
| **Together** | Skiing is better with friends; friends are the core of the app. |
| **Aware** | Pistio knows where you are, who’s near and what the mountain is like, and wakes up on its own. |
| **Effortless** | The app does the boring parts: your day starts and stops itself, what you need is one tap away. |
| **Respectful** | Of your battery: GPS only when it’s needed, close to zero cost when you’re not skiing. |
| **Calm** | Never chatty while you ski. Only alerts that matter, when they’re relevant. |
| **Private** | Private by default: friends see you only at the same resort at the same time, and friendships go both ways. |
| **Contagious** | The network effect: every skier makes Pistio better for everyone, and brings their friends. |
| **Honest** | Real data from real skiers, with its age shown, never made-up numbers. |
| **Self-improving** | Every day Pistio learns from real use and ships better. |
| **Snappy** | Hip, fun, fast: bold snowboard look, instant response, nothing boring. |
| **Offline-first** | Works on the slope with no signal: map, routing and recording all on the phone. |

## Together

Friends are the reason Pistio exists. When a feature competes with friends for space or attention, friends win.

- **See each other.** At the same resort, friends see each other live on the map: position, status, where they’re heading and when they’ll arrive, battery.
- **Reach each other easily.** One-tap quick messages (“Wait for me”, “Lunch?”), a short typed one when those don’t fit, and a route to any friend. “Need help” always gets through, in every mode.
- **Ski as a crew.** Groups are long-lived crews (the yearly trip). One reusable group link works in WhatsApp; anyone invites, only the creator removes. Members see each other even if they aren’t friends. One active group at a time; after 3 days without skiing, back to friends mode.
- **Adding friends is effortless.** Shake phones together (iOS and Android), scan a QR code, or send the invite link. All three always stay available.
- **Friendship is mutual.** Always two-way, only after both accept. Never “following”.

## Aware

Pistio pays attention so you don’t have to. It knows roughly where you are, sleeps when you’re away, and wakes up by itself the moment it matters.

- **Wakes up at the resort.** Arriving at any ski area, even after months away, Pistio notices and greets you. No need to remember to open it.
- **Knows when you’re skiing.** Your day starts when you’re clearly on a lift or slope and ends when you clearly leave.
- **Knows who’s near.** Friends arriving, a friend already skiing here, your crew splitting up: you hear about it at the right moment.
- **Knows the mountain right now.** Live lift queues, real conditions at the top (not in town), and ETAs that use your own pace and today’s crowd.
- **Aware of every resort, even from your sofa.** Explore any resort from home: slopes, lifts, weather, multi-day forecast, webcams, how many Pistio skiers are there today, and how you’d get from the hotel to that restaurant (a route preview from any start you pick). Two states only, home or in a resort; Start appears only when you’re physically there.

## Effortless

If the user has to remember something, Pistio tries to do it for them.

- **The day records itself.** Other trackers miss your first runs when you forget to press Start, and count the drive home when you forget to stop. Pistio starts once you’re on a lift or slope, pauses when you stop, and ends when you clearly leave. When it isn’t sure, it asks, with Undo.
- **What you need, one tap away.** Toilets (including accessible ones) and food on the mountain, on the map and reachable with a route like any slope.
- **Food that fits your day.** Skiers report what each hut serves and how it is: a quick bite to grab and go, or a sit-down meal worth the stop. (Food and toilets are not built yet.)
- **Fewer taps everywhere.** Right defaults, one-tap reports, routes that already know your pace and the queues.

## Respectful

Pistio respects your battery. A typical user skis about 5 trips a year, so the rest of the year Pistio must cost close to nothing.

| Where you are | What Pistio does | Location icon |
| --- | --- | --- |
| Away, app closed | Geofences around ski areas plus a low-power check about every 6 hours | Never |
| Arriving near a resort | A lift-station geofence wakes it; a short GPS check (5 min max) confirms | Only during that check |
| At the resort, day not started | Geofences only until you’re clearly on a lift or slope | No |
| Ski day running | Precise GPS; lower rate on lifts and when paused | Yes |
| App open | GPS is fine, especially on a location tap | Yes, while open |

- While you stay at a resort, the “moved away” geofence shrinks to 12 km, so leaving ends the 7 AM weather notification. It costs one coarse check when you cross it, no GPS.
- No polling loops; network batched; ski days are backed up once a day (evening, or after 24 h) and right after sign-in, never while recording.
- Android behaves like iOS, including background location, with Play’s declaration done properly.
- Changes that touch location or networking report their energy impact.

## Calm

Pistio never nags while you’re skiing.

- No prompts, nudges or celebrations mid-run; they wait for the next stop or app open.
- Only alerts that matter, and only when they’re relevant to you or your route (a closure ahead, a friend who needs help). No alert per report.
- One switch per notification type, on by default; “Need help” can’t be turned off.

## Private

Private by default; sharing is something you choose, and it stays local.

- Live location goes only to friends at the same resort at the same time. Friends at home see nothing except quick messages you send on purpose.
- Friendships always go both ways, only after both accept. Never “following”.
- Group members see each other only in group mode, only at the resort.
- Nobody to see it, nothing sent: with no friend and nobody else in your groups, the live location isn't sent and friends' locations aren't asked for. One position per ski day remains, for "you skied near", fresh snow and season opening. Live location never leaves the phone outside a ski area.
- Pistio staff can access people's data, location included, with the sole goal of improving the app (Bogdan, 2026-12-28), and Bogdan gets a WhatsApp naming who started a ski day and where. So texts never say that only friends, or only you, can see something: say "other skiers". Typed messages stay unread unless reported.
- One position per shake when adding a friend, never continuous location.

## Contagious

The network effect: the more people use Pistio, the more useful it is for each of them, exactly like Waze. And we use that same network to grow.

1. A skier uses Pistio and quietly contributes: lift queues measured automatically from people actually queueing, ride times, pace on each slope.
2. They add one-tap reports: icy, fog, powder, crowded, closed, accident, what the weather is really like up there.
3. Everyone at that resort gets better answers: live queues, honest conditions, ETAs that know today’s crowd.
4. Skiers pull their friends in, because the app is only fun when the crew is on it.
5. More skiers, more data, a better app. Back to 1.

- Contributing costs nothing: automatic where possible, one tap otherwise.
- Invitations live in the moments that matter (arrival, groups, sharing a day), never spammy.
- Dormant users come back for genuinely useful notices: arriving at a ski area, friends skiing, season opening, fresh snow where they ski.
- Later, maybe: match your phone contacts to find who’s already on Pistio (only with clear consent).

## Honest

Every number in Pistio comes from somewhere real, and says how fresh it is.

- Queue times, conditions and reports come from real skiers and real sensors, with their age shown (“Icy · 4 min”).
- No made-up numbers. When we don’t know, we say so or fall back to a clearly labelled default.
- Old data fades or disappears rather than pretending to be live.

## Self-improving

Pistio gets better every day on its own data.

- Usage and errors are logged per user, and every evening the day’s real data is reviewed to find what broke or confused people.
- Fixes and improvements ship as a new build the same day; a build is never held for one slow fix.
- **The Waze for skiers.** Bogdan: “we always learn from our users. any data is amazing data”. For every feature, ask what skiing itself can teach us: a lift someone rides is open, the height at a lift’s top corrects the map, a slope many ski exists. Only what the map needs leaves the phone, never who was there.
- Routing and ETAs keep learning: personal pace from history, real lift ride times, waits by time of day and weekday.

## Snappy

Hip, modern, fun and fast. The full look and feel is in the [Pistio design system](https://claude.ai/artifact/9ysx4jCi6X3q1TxRVSW5Ay).

- Bold snowboard energy: poster type, night-blue and neon, colored icon tiles, never a plain list of blue text.
- Every tap answers within 100 ms with motion or a haptic; screens load instantly from what’s on the phone.
- Lean: no new tabs or map buttons (Events, the fifth tab, was Bogdan's call in December 2026). New features fold into what exists; we rearchitect rather than pile on.
- Same look and feel on iPhone and Android.

## Offline-first

The mountain has bad signal, cold batteries and gloved hands. Pistio works anyway.

- Map, pistes, lifts, routing and recording all live on the phone.
- Only your current position and “heading to” sync live; everything else syncs later.
- A screen with no network still looks complete, showing cached data with its age.
- Big targets for gloves, high contrast for sun glare.

## How we decide

Every feature answers one question per keyword before it is built. A “no” means rethink it.

- [ ] **Together:** does it make skiing with friends better, or at least not get in its way?
- [ ] **Aware:** does it act at the right moment without the user having to think about it?
- [ ] **Effortless:** does it save a step or something to remember?
- [ ] **Respectful:** does it keep GPS off until needed and battery drain low?
- [ ] **Calm:** does it stay quiet while someone is skiing?
- [ ] **Private:** do only friends at the same resort see anything live?
- [ ] **Contagious:** does it get better with more users, or give people a reason to bring a friend?
- [ ] **Honest:** is every number real, with its age?
- [ ] **Self-improving:** will we see in the logs whether it works?
- [ ] **Snappy:** does it pass the design system and feel instant?
- [ ] **Offline-first:** does it work with no signal?
