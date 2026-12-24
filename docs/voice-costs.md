# Voice: what it costs and how we'll pay for it

## Today: free

Every piece of voice runs on the phone or watch. Pistio pays nothing per request.

| Step | Where it runs | Cost to Pistio |
| --- | --- | --- |
| Speech → text | iOS `SFSpeechRecognizer`, Android `SpeechRecognizer`, watch dictation. On-device when the language supports it | none |
| Understanding ("take me to slope 32", "where is everyone") | `VoiceCommands` in the shared core: rules, no AI | none |
| Answers, turn-by-turn guidance, regroup updates | shared core (routing, `VoiceGuide`, `Regroup`) | none |
| Text → speech | iOS `AVSpeechSynthesizer`, Android `TextToSpeech`, with the best voice installed on the phone (`PhoneVoices`). Settings → Voice says how to get a better one. Once downloaded (Shared `VoiceDownload`: after the first sentence, on Wi-Fi, battery above 70%), Pistio's own voice (Supertonic 3, 137 MB, on the phone) speaks instead | none |

This also means voice works with no signal, which is normal on a mountain. Anything that matters for
safety (guidance, "where is everyone", wrong-turn and stopped-skier alerts) must **stay on the device and
free**. It should never depend on a server or a paid plan.

**No LLM on the phone** (decided 2026-12-24). The models built into phones only run on recent ones, and Apple's has no
Romanian; shipping our own would add hundreds of megabytes to gigabytes. Instead, the rules learn more requests
(`VoiceCommands`, `LiftQuestions`, `VoiceAnswers`).

## Where an LLM would come in

As an **optional fallback** for what the rules don't understand:

- "Is there an easier way down that avoids the moguls?" (without the moguls, the rules answer it)
- "Where can we get lunch with a view that Ana can reach too?"
- "I want a long red run in the sun, then a coffee"

Request by request, it would go like this (not built; no request goes to an LLM today):

- Understood on the phone: free, always used first.
- Not understood, the plan allows the cloud, and the phone is online: goes to the Pistio backend, which calls the LLM.
- Offline, or the allowance is used up: the skier gets the local answer ("try 'take me to slope 32'").

Before building it, look at how many `voice` / `command` diagnostic events weren't understood. If almost everything is
understood on the phone, the LLM isn't needed yet.

## Estimated LLM cost per request

The model never runs in the app. The app calls the Pistio backend, the backend calls the model, and the
API key never leaves the server. Assumed request size:

- ~4,000 tokens of fixed instructions plus the resort's slope/lift catalogue. This is the same for every
  skier at a resort, so it can be **prompt-cached**.
- ~200 tokens for the request and context (where you are, your group, open lifts).
- ~80 tokens out: a structured intent the app executes (a destination, a route preference), not a
  free-form essay.

List prices (per million tokens, Anthropic API, Nov 2026; check before deciding): Haiku 5.5 $0.10 in /
$0.50 out; Sonnet 5.5 $2 / $10, cached reads $0.10; Opus 5.5 $4 / $20, cached reads $0.20.

| Model | Cached prompt | Uncached prompt |
| --- | --- | --- |
| Claude Haiku 5.5 | — | ≈ $0.0005 |
| Claude Sonnet 5.5 | ≈ $0.0016 | ≈ $0.009 |
| Claude Opus 5.5 | ≈ $0.003 | ≈ $0.018 |

These are rough, before cache writes and model thinking. Thinking tokens are billed as output: request a
low effort level for this kind of call, and measure.

What that means per user, assuming **10 fallback requests per ski day**:

| | Haiku 5.5 | Sonnet 5.5 (cached) | Opus 5.5 (cached) |
| --- | --- | --- | --- |
| Per ski day | ~$0.005 | ~$0.016 | ~$0.03 |
| 10-day season | ~$0.05 | ~$0.16 | ~$0.32 |
| Heavy talker (100/day, 10 days) | ~$0.50 | ~$1.60 | ~$3.20 |

The LLM is unlikely to be the biggest running cost. Live-location relay for groups, map/tile hosting and
the app-store fee on subscriptions (15–30%) probably are. Pick the model with a small eval built from real,
consented pilot requests. Start with the cheapest model that passes.

## The plan

1. **Now: local only.** Ship, and watch how many `voice` / `command` events were not understood.
2. **Launch: Pistio covers it.** Plan `LAUNCH`: the cloud fallback is on, unlimited for users, everything
   metered (requests and tokens per user). The backend enforces what the app can't:
   - Verify the Google ID token on every call; no anonymous use.
   - Per-user abuse ceiling (e.g. 200 requests/day).
   - Global monthly spend cap with alerts, and a remote switch that falls back to local-only.
   - Prompt caching per resort, structured output, short answers.
3. **Then: paid tier, priced from launch data.** Plan `FREE`: a monthly allowance (placeholder 30 smart
   requests). Plan `PLUS`: unlimited, sold as a subscription through App Store / Google Play billing,
   bundled with other premium features rather than "pay to talk". When the allowance runs out, the skier
   gets `LIMIT_REACHED`: one sentence offering Plus, and every local command keeps working.

**Never paywalled:** guidance, navigation commands, recording, "where is everyone" and the group safety
alerts. They're local and free to run anyway.

## Privacy

Only requests the parser doesn't understand would ever leave the phone, and only under a cloud plan. Say
so in the privacy policy, and ask before using any request to improve the parser or build evals. Store
counts, not audio.

## Pistio's own voice: on, tests only, off

`site/voice/1.json` decides, without a new app build (merge a change to `main`; apps look every 6 hours at most):

- `"everyone": false`: only TestFlight and developer builds download it.
- `"everyone": true`: everybody, by the rules in Shared `VoiceDownload`.
- the whole file replaced by `{"off": true}`: nobody downloads it, and phones that have it delete it and go back
  to the phone's own voice.

The voice files are in the public Cloudflare bucket `pistio-maps`, under `voice/2/` (https://maps.pistioapp.com/voice/2/), checked against
the checksums in the manifest. A copy is in the GitHub release `voice-2`. New files go in a new folder, never over old ones. The
licence (Open RAIL-M) travels with them.
