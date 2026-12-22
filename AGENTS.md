# Model and tool preferences

- Use Astra only for heavy, important, exceptional tasks that warrant it. Do not select Astra for routine work.
- Prefer Sol and the `agy` CLI much more frequently for everyday work, when available and suitable for the task.
- Apply this preference when choosing models or execution tools. Do not claim to have switched the active conversation's model unless it has actually changed.

# Task reporting

- Do not record model names or token usage under completed tasks or in task reports. The user has revoked the previous accounting requirement.

--- project-doc ---

# SDM implementation rules

## Web panel is a presentation layer for the Android app

- Every new or changed user-facing Android feature must ship with a corresponding web panel UI in the same task. The only exclusions are the in-app browser, Android permission management, and phone notification settings. Keep those three out of the web panel. For mixed features, expose the remaining functionality.
- Before marking a feature complete, verify that its controls are reachable on the web, that actions invoke the same Android implementation, and that both interfaces reflect the resulting phone state and errors. An API route alone does not count as a web UI. Report any gaps explicitly.
- The phone app is the sole authority for product behavior, data and operations. The web panel may only display app-provided state, collect input and forward explicit user actions to the phone.
- Never add web-only features, independent work, background processing of downloads, or separate business rules in JavaScript or web API handlers. Implement each capability in the Android app first. Both interfaces must use the same app logic.
- Keep validation, duplicate detection, eligibility, queue order, status, counts, scheduling, retries, storage decisions and transfer execution in shared Android code. API handlers only authenticate, decode requests, invoke that code and serialize its results.
- Browser code may manage presentation, navigation, form drafts and transport. When disconnected, show the connection state and never simulate outcomes or run operations locally.
- Verify that the same inputs produce the same decisions on the phone and in the web panel. Fix discrepancies in the shared implementation.

## Design fidelity is mandatory

- Keep the Android app and web panel UI English-only. Preserve user-entered text and file names in any language.

- Use the live Android Settings tab as the visual standard for all new and changed app UI unless the user explicitly specifies otherwise. Preserve approved layouts and navigation. For shared visual styles, Settings takes precedence over conflicting mockups and prototype values.
- Reuse the Settings components and theme tokens for typography, colors, icons, switches, cards, dividers, spacing, corner radii, states and actions. Extract shared components where needed. Do not fork styles or hardcode substitutes. Compare the result against Settings on the same device, theme and font scale.

- The Open Design prototype at `/Users/espitman/Library/Application Support/Open Design/namespaces/release-stable/data/projects/13ab3c0f-1414-409f-934f-981d4a24c89f/index.html` is the reference for layouts, interactions and visual details not covered by the Settings standard above.
- Every implemented screen, component, sheet, dialog, control, state, animation, string, icon, font, color, radius, size, spacing, safe-area inset, and interaction must match that reference pixel for pixel.
- Do not substitute generic Android or Material UI when the reference contains a custom design.
- Do not add behavior or visual elements that are absent from the reference unless the user explicitly requests them.
- Do not simplify or approximate a referenced interaction. Reproduce its exact structure and visible states.
- A change with any avoidable visual or interaction difference from the reference is rejected and must not be presented as complete.
- After implementation, capture the actual connected-device UI at the same logical viewport and compare it against the rendered reference before reporting completion.
- The user-requested removals remain authoritative: do not restore `Always keep active`, automatic media detection/downloading, or YouTube-specific access.

## graphify

This project alone has a local code graph at `graphify-out/graph.json`. Do not merge it into Graphify's global graph or activate Graphify for other projects.

- For questions about this project's structure or dependencies, start with `graphify query "<question>"`. Use `graphify path "<A>" "<B>"` or `graphify explain "<concept>"` for focused relationships.
- Verify important findings against the original source files before treating them as facts. The graph may be incomplete or stale, especially after code changes.
- After modifying this project's code, run `graphify update .` to refresh the local graph. Do not run a global update.
