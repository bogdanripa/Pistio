# One folder per resort

`<area id>/` holds what the live status routine knows about one ski area (`../ROUTINE.md`):

| File | What it is |
| --- | --- |
| `notes.md` | What works, what was tried, when and why it failed, when to try again. Always there. |
| `connector.json` | Where the board is, and which of the resort's slopes and lifts are which of ours. |
| `connector.js` | `requests()` and `read()`: how to fetch the board and read it. |
| `fixture.json`, `expected.json` | A real answer from the resort, and what we should read in it. |

The server runs the connectors (`server/live.js`, `server/liveparse.js`). `node live-status/check.mjs` checks them all.
