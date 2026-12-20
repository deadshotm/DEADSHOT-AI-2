# DEADSHOT AI — Final Home Screen & AI Orb Visual Specification

Status: User-approved visual direction (2026-12-19)

## Source of truth
Use the latest user-uploaded portrait Home Screen reference showing the hooded sentinel, oversized icy-blue moon, futuristic city, spiral emblem, illuminated platform, Tap to Talk control, and four bottom navigation items.

## Replace previous selections
This decision supersedes all previous Home Screen background and AI Orb artwork selections, including the earlier Orb #10. Do not combine the older designs with this one.

## AI Orb
The AI Orb is the large metallic silver spiral / vortex emblem in the center of the latest reference. It has a bright cyan-blue-violet core and sweeping blue/violet orbital energy trails. It is not a brain icon. No brain glyph, brain silhouette, or brain texture may appear inside the Orb.

The Orb is the primary interaction surface for the Master Brain. Its visual state must reflect actual runtime state:
- IDLE: slow, subtle motion.
- LISTENING: clear listening pulse.
- THINKING / PROCESSING: faster rotation and brighter core.
- SPEAKING: steady voice-synchronized pulse where available.
- ERROR: visible but restrained error state.

Tapping the Orb or Tap to Talk starts the voice interaction flow only after required Android microphone permission is granted.

## Background and composition
- Hooded sentinel in the upper center.
- Large luminous icy-blue full moon behind the sentinel.
- Dark futuristic city structures on both sides.
- Deep navy/black palette with electric blue and violet accents.
- Circular illuminated platform beneath the Orb.
- Preserve the reference's dramatic cinematic contrast and portrait-first layout.

## Home controls
- Settings control at upper left.
- Online/offline and active model status at upper right, driven by actual runtime.
- DEADSHOT AI wordmark and “YOUR ULTIMATE AI ASSISTANT” tagline.
- Main action: “Tap to Talk”; secondary text: “Speak • Ask • Create”.
- Bottom navigation: Home, History, Studio, Security.

## Engineering constraints
- Native Android / Jetpack Compose.
- Keep the visual layer lightweight for Android 11 / 6 GB RAM.
- Do not bundle large model weights or duplicate image assets.
- Offline mode must still render the Home Screen.
- Never display fake “Online”, “Ready”, or model-loaded states.
- Do not claim a successful APK build or physical-device validation until those checks have actually passed.

## Asset fidelity note
The current branch implements a lightweight native spiral Orb approximation. Pixel-identical fidelity to the uploaded reference requires the exact approved image asset to be added under app/src/main/res/drawable-nodpi/ and wired into the same state-aware Orb component. The uploaded image is the visual source of truth.
