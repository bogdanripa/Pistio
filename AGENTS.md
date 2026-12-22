# Pistio development

- Move the GitHub issue to In progress when starting work. Mark completed issues Done and record any release checks.
- Run tests affected by the change before merging. Reserve the full suite for explicit requests.
- Every feature needs comprehensive structured diagnostics for the daily log review. Use the existing Diag pipeline on both platforms with matching categories, event names and field types. Cover actions, outcomes, decisions, timing, skipped work, offline queues, failures, retries and recovery where applicable. Include actionable reason codes and counts. Log state transitions and summarize repetitive events to protect battery and log capacity.
- Keep secrets, authentication data, free-form user content, personal identifiers and precise positions out of event payloads. Test diagnostic behavior alongside feature logic.
