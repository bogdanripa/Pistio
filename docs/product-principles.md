# Pistio product principles

Living version (with comments): https://claude.ai/artifact/LyXwA4iKfbYtAQU5T5TijR. This file is the copy every build follows. Update both together. Look and feel: `docs/design-system.md`.

## What Pistio is

Pistio is the app you open to ski with your friends: see where your crew is, get to them, and know what the mountain is like right now, because everyone on Pistio tells everyone else. Every feature stays true to seven values:

1. **Friends first.** Skiing is better together. Seeing, reaching and grouping with friends is the core, not an add-on.
2. **Convenience.** Pistio does the boring parts for you: your day starts and stops by itself, and what you need on the mountain (a quick bite, good food, a toilet) is one tap away.
3. **Grows by itself.** Every user makes Pistio better for the next one, like Waze. Friends bring friends because the app is worth more when they are on it.
4. **Invisible until needed.** We know roughly where you are, sleep when you're away, and wake up when you reach a ski resort. GPS only when it earns its battery.
5. **Explore from anywhere.** From your sofa you can visit any resort: slopes, lifts, weather, webcams, who's skiing there.
6. **Works on the mountain.** No signal, cold battery, gloves on: Pistio still works.
7. **Lean and alive.** Few screens, no clutter, a bold snowboard feel.

## Friends first

When a feature competes with friends for space or attention, friends win.

- **See each other.** On the same resort, friends see each other live: position, status, where they're heading and ETA, battery.
- **Reach each other easily.** One-tap quick messages and a route to any friend. "Need help" always gets through, in every mode.
- **Ski as a crew.** Groups are long-lived crews. One reusable group link (works in WhatsApp); anyone invites, only the creator removes. Members see each other even if not friends. One active group at a time; after 3 days without skiing, back to friends mode. Roster cached offline.
- **Adding friends is effortless.** Shake phones (iOS and Android), QR code, or invite link. All three always available.
- **Friendship is mutual.** Two-way only, after both accept. Never "following".
- **Privacy by place.** Live location only to friends at the same resort at the same time. Friends at home see only quick messages you send on purpose.
- **Not chatty on the slope.** No prompts or nudges mid-run; they wait for the next stop or app open.

## Convenience

Pistio removes the small hassles other ski apps leave to you. If the user has to remember something, we try to do it for them.

- **The day records itself.** Other trackers miss the first runs when you forget to press start, and count the drive home when you forget to stop. Pistio starts your day once you're on a lift or slope, pauses when you stop, and ends it when you clearly leave the resort. When unsure, it asks instead of guessing.
- **Find what you need fast.** Toilets (including accessible ones) and food on the mountain, on the map and routable like any slope.
- **Food that fits your day.** Skiers report what a chalet or hut serves and how it is: a quick bite to grab and go, or a sit-down meal worth the stop. Reports feed the same crowd loop as queues and conditions. (Food and toilets are not built yet.)
- **Fewer taps everywhere.** Right defaults, one-tap reports, routes that already know your pace and the queues.

## Grows by itself

Pistio gets more valuable with every skier on it, like Waze. Every feature feeds this loop:

1. A skier uses Pistio and quietly contributes: lift queue times measured automatically, ride times, pace per slope.
2. They add one-tap reports: icy, fog, powder, crowded, closed, accident, real weather up there.
3. Everyone at that resort gets better answers: live queues, honest conditions, ETAs that know today's crowd.
4. Skiers pull their friends in, because the app is only fun when the crew is on it.
5. More skiers, more data, better app. Back to 1.

Rules:

- Contributing costs nothing: automatic where possible, one tap otherwise.
- Reports show up for others at once, with their age.
- Routing and ETAs are dynamic: personal pace from history, real lift ride times, waits by time of day/weekday adjusted live by today's crowd.
- Invitations live in the moments that matter (arrival, groups, sharing a day), never spammy.
- Bring dormant users back with genuinely useful notices: arriving at any ski area, friends skiing, season opening, fresh snow where they ski.

## Location awareness and battery

A typical user skis ~5 trips a year, so the rest of the year Pistio must cost close to nothing.

| Where you are | What Pistio does | Location icon |
| --- | --- | --- |
| Away, app closed | Geofences around ski areas + low-power check ~every 6 h | Never |
| Arriving near a resort | Lift-station geofence wakes it; short GPS check (≤ 5 min) confirms; arrival notice | Only during that check |
| At the resort, day not started | Geofences only; day auto-starts once clearly on a lift/slope (iPhone), with Undo | No |
| Ski day running | Precise GPS; lower rate on lifts/paused; auto-pause; auto-stop on leaving | Yes |
| App open | GPS fine, especially on a location tap | Yes, while open |

- No polling loops; network batched; day uploads ~hourly and at Finish.
- Only current position + "heading to" sync live, only to friends at the same resort.
- Android matches iOS, including background location (with Play's declaration).
- Changes touching location or networking report their energy impact.

## Explore from anywhere

- **Two states: home, or in a resort.** Search, list pick, or zooming in close enters a resort; panning away = home. Location button = home, or the resort you're physically at / recording in. Relaunch starts at home.
- **Everything except Start.** Slopes, lifts, weather, forecast, webcams, "N Pistio skiers today" (hidden at 0). Start only when physically there.
- **Conditions on the mountain, not in town**: on-mountain reference points (e.g. gondola top ~2000 m), weather APIs + skiers' reports, multi-day forecast.
- **Webcams**: named list per resort, carousel, user-suggested and moderated.
- **One compact Conditions summary** that expands; no new tab or map button.

## Offline-first and lean

- **Works with no internet.** Maps, pistes, lifts, routing on-device. Offline screens look complete with cached data + its age.
- **Don't overcrowd.** No new tabs or map buttons; fold features into what exists; rearchitect rather than pile on.
- **Respect attention.** Quiet while skiing; one switch per notification type, default on; "Need help" always on.
- **Ship fast, test properly.** New build within an hour of an ask; fold late fixes into the next build. Scripted UI tests on iOS and Android; every screen passes the design system's UI/UX review.

## How we decide

Every feature answers these before it is built. A "no" means rethink it.

- [ ] Makes skiing with friends better, or at least doesn't get in its way?
- [ ] Saves the user a step or something to remember?
- [ ] Gets better as more people use Pistio, or feeds data back to everyone?
- [ ] Gives people a reason to bring a friend?
- [ ] Keeps GPS off until needed and battery drain low?
- [ ] Works with no signal?
- [ ] Fits an existing screen without a new tab or map button?
- [ ] Stays quiet while someone is skiing?
- [ ] Respects privacy by place?
- [ ] Same on iPhone and Android?
- [ ] Passes the design system's look and feel?
