# DEADSHOT AI — YouTube Autonomous Publishing

## Product decision
ZIP delivery is not the user-facing delivery workflow. A finished documentary or Short remains in app-private project storage and proceeds to an approval-bound YouTube publishing workflow. No ZIP is required for normal production.

## Per-video workflow
1. Finish render and independent media QA (including checksum, actual MP4 tracks, dimensions, duration, frame rate and audio format).
2. Prepare a metadata draft for that exact video: title, description, hashtags, search tags, chapters/timestamps where applicable, key points, category, language, audience declaration and thumbnail.
3. Run metadata validation and show a complete review screen. Chapters are generated only when real timeline/scene timecodes are available; never invent timestamps.
4. User reviews/edits metadata and selects visibility: Private, Unlisted, Public or a scheduled publish time.
5. Bind approval to the exact video SHA-256, metadata SHA-256, visibility and approval time. Any edit, re-render, thumbnail replacement that changes the approved package, or visibility change invalidates approval and requires review again.
6. Obtain Google OAuth authorization through the supported Google identity/YouTube Data API flow. Explain requested scopes; do not collect passwords or embed client secrets in the APK.
7. Upload with resumable upload, initially Private where API semantics allow; attach metadata and thumbnail; verify returned video ID/status. Publish or schedule only after the exact approval is revalidated immediately before the visibility-changing API call.
8. Save upload result, video ID, URL, visibility, timestamps, metadata snapshot and error/retry state to Creator History. Retry resumable failures safely without duplicate uploads.

## Approval and safety
- No autonomous Public/Unlisted/Scheduled publication. Explicit user approval is required for every video.
- Changing title/description/tags/chapters/thumbnail/visibility after approval invalidates the approval.
- Made-for-kids and synthetic/altered-content declarations must be surfaced for user confirmation where applicable; do not infer legally significant declarations silently.
- Never upload a failed-QA video or a video with unresolved rights/research blockers.
- Show quota/auth/network errors and keep the local final MP4. Do not claim an upload succeeded until YouTube returns a verified video ID.
- User can choose to upload as Private first and then approve a separate publish action. This is the safest default.

## Implementation status (repository)

The current feature branch contains the following implementation pieces:

- `CreatorYouTubePublishingContract.kt`: metadata validation, chapter data, visibility, approval binding and publisher boundary.
- `CreatorYouTubeApiClient.kt`: direct YouTube Data API v3 / YouTube Analytics API v2 HTTP adapter, including channel/video/comment reads, comment reply/moderation, metadata and visibility changes, scheduling, playlist operations, resumable MP4 upload, thumbnail upload and analytics queries.
- `CreatorYouTubeChannelManager.kt`: full-channel operation contract, capability model and exact-action approval gate.
- `CreatorYouTubePublishJobStore.kt`: encrypted publishing job journal and retry state, now created by the app runtime with the Android Keystore project protector. Publish approvals expire after ten minutes by default and are revalidated before state transitions.
- `CreatorYouTubeMetadataDraftFactory.kt`: metadata draft generation from available timeline and verified evidence.

**Integrated in this branch:** Google Identity Services Android OAuth authorization is wired to the Security screen; the `CreatorYouTubeApiClient` channel manager and encrypted publish-job journal are also instantiated by `DeadshotRuntime`. It requests YouTube read, upload, account-management and Analytics scopes; the owner completes consent in Google. The app keeps the short-lived access token in memory and calls Google Identity authorize() again to obtain a fresh token after expiry. It does not store a refresh token or client secret on-device. The API adapter is still not usable until the owner configures the Android OAuth client for package com.deadshot.ai and the exact signing certificate, installs the resulting APK, and completes consent. The account/channel identity must then be verified by loading the channel profile. No live channel action is claimed.

## YouTube metadata requirements
- Main documentary and each Short receive separate metadata drafts.
- Description may include a concise summary, source/reference section and disclosure text; chapters only for long-form videos with verified timecodes.
- Hashtags and tags are distinct fields; avoid keyword stuffing.
- Key points are included in description when useful, not as fabricated chapter timestamps.
- Thumbnail is attached through the supported thumbnail API after upload and is part of the review state.


## Google Cloud and OAuth setup (owner prerequisite)

1. Create or select a Google Cloud project owned by the channel operator.
2. Enable **YouTube Data API v3** and **YouTube Analytics API**.
3. Configure the OAuth consent screen and publish/test it according to Google's current requirements.
4. Register an Android OAuth client for application ID `com.deadshot.ai` using the exact signing-certificate SHA-1 fingerprint of the build being installed. Debug and release signing certificates are different; register the one actually used.
5. Request only the scopes required by the selected feature. The adapter checks scopes before calls. Typical scope families include YouTube read/manage/upload and YouTube Analytics read-only. The app must explain consent and allow the owner to disconnect.
6. Do not place a client secret, access token, refresh token, or service-account private key in source control, APK resources, logs, or ordinary preferences. Use the supported Google Identity Android authorization flow. The current on-device implementation stores no long-lived refresh token or client secret; short-lived access tokens remain in memory and are reacquired through Google Identity after expiry.

The application ID and signing fingerprint must match the installed APK. A successful Google Cloud setup alone does not mean the Android app has completed OAuth integration.

## Capability and API limits

- Uploads of long-form videos and Shorts use the same YouTube video upload API; format, duration, title and metadata are still validated as separate content jobs.
- Comment moderation and reply capabilities depend on the authenticated channel owner's permissions and YouTube API behavior. Unsupported or restricted operations must be surfaced as unavailable, not silently simulated.
- Analytics availability and metrics depend on channel authorization, reporting delay and API-supported dimensions/metrics.
- `CreatorYouTubeResumableUploadEngine` now transfers bounded 8 MiB chunks, persists the Google-issued session URL and acknowledged byte offset in the encrypted job journal, and queries YouTube's server-side Range state before resuming. A lost response therefore reconciles to the server offset instead of blindly resending the last chunk. Session URLs are validated against the exact Google upload host/path before the OAuth token is sent.
- Video and top-level comment list methods now return a `CreatorYouTubePage` with `nextPageToken` and `totalResults`; the dashboard must request subsequent pages until the token is null.
- Playlist API coverage includes paginated listing, creation, editing, deletion, adding videos and removing playlist items; all mutations use distinct exact-payload owner approvals.
- New video uploads are staged as **private**. Public/unlisted visibility is a separate owner-approved operation; scheduling rejects malformed or past UTC timestamps.
- The resumable coordinator is constructed by `DeadshotRuntime`; the publishing UI/orchestrator still needs to call it instead of the legacy one-shot `uploadVideo` method. Live OAuth/account upload and target-device acceptance remain pending. Expired sessions clear their saved capability and require a fresh exact-content owner approval before a new session can be created.


## Studio audio integration status

The Master Brain now registers a real local Sound Designer stage. It loads the latest SHA-256-verified offline narration manifest and uses the bounded-memory PCM mixer to create a stereo 48 kHz narration master WAV in app-private project storage. A unit test covers this execution path. This is a genuine audio render, but it is not the finished cinematic soundtrack: licensed music, ambience, SFX acquisition, provenance verification, noise processing and final loudness/mastering still need their dedicated engines and QA.


## Metadata materialization
The upload/update adapter now writes verified scene chapters into the description only when the timeline contains at least three chronologically spaced chapters beginning at 0:00. It appends the approved hashtags to the description (hashtags are not a separate YouTube API field) and enforces the 5,000-character description, 15-hashtag and 500-character combined-tag limits before mutation.
