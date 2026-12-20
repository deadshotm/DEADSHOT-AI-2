# DEADSHOT Frontend Scope

This document is the persistent UI boundary for DEADSHOT. New capabilities must follow it unless the owner explicitly changes the decision.

## Only four top-level destinations

1. **Chat** — the primary conversational interface to the single Master Brain.
2. **History** — saved conversations and content projects, with save, archive, restore, delete, permanent delete, and version history controls as the storage backend supports them.
3. **Studio** — one content-creation workspace for briefs, research, scripts, storyboards, voice, visuals, editing, preview, rendering, thumbnails, metadata, and publishing workflows.
4. **Security** — permissions, approval policy, privacy/data-routing controls, model/provider configuration, and device/security diagnostics.

Do not add separate Home, Modules, Skills, Agents, Tools, Device, Voice, Research, Sound Designer, Video Editor, or other capability tabs/menus.

## Backend-only capabilities

All specialist skills, agents, tools, connectors, model routing, research services, production engines, and automation workflows remain in the backend and are orchestrated by the Master Brain. Examples include research/fact-checking, scriptwriting, sound design, professional video editing, voice generation, scene planning, rendering, publishing, and analytics.

The frontend may show a concise status or contextual control inside Chat, History, Studio, or Security when it is necessary to complete a user task. It must not expose a browsable skill catalogue or create a new top-level destination for each capability.

## Interaction rules

- Chat is the default launch destination.
- Studio starts and manages content projects; it may hand a project brief to Chat/Master Brain.
- History owns user-facing project and conversation lifecycle actions.
- Security owns setup and permission controls; setup screens are nested inside Security and are not additional primary navigation items.
- Keep the app lightweight and focused. Do not add decorative dashboards or capability directories that duplicate backend functions.
