# Product

<!-- impeccable:product-schema 1 -->

## Platform

android

## Users
- Grandparents look at the frame, a 6-colour e-ink photo frame at home. They never operate it.
- Parents send photos and drawings from the Android app and manage the history.
- Children sometimes send with a parent's help; drawings by children are credited to them ("drawn by").

## Product Purpose
A family photo frame that shows pictures and children's drawings sent from phones. The frame wakes on a server-set schedule, shows the next picture, and sleeps. Success: grandparents see fresh, well-rendered pictures, and sending takes a parent seconds.

## Positioning
A private, family-only frame: the sender is a signed-in family member, the author can be a child, and the server paces pictures to the e-ink wake cycle (default slots, per-day or per-time scheduling) instead of showing them instantly.

## Operating Context
- Parts: FastAPI server (atchou.lasarriette.be), Android app (Kotlin/Compose), ESP32 firmware for the e-ink frame.
- Panel: 800x480, 6 colours, so pictures are dithered or palette-mapped server-side. The app previews the server render.
- The app is distributed as an APK from the server, with in-app updates. A small web landing page offers the download to first users.
- Parents use the app on a phone, often in landscape on the camera screen, and sometimes offline (outbox).

## Capabilities and Constraints
- UI is French only, or French first.
- E-ink is 6 colours, not 7.
- Scheduling: undated posts follow the default slots; a day-only post splits the day's window; a day plus time uses that exact time.
- Google sign-in gates the app, with an email allowlist.

## Brand Commitments
- Name: Atchou. The logo is `app/atchou_logo_mesh.svg`, used as the app icon and the website favicon.

## Evidence on Hand
Working app, server and frame. No testimonials, metrics or marketing copy exist; do not invent any.

## Product Principles
- The grandparents' frame result matters most; the app serves it.
- Sending a picture should take seconds, with the fewest decisions.
- The preview must match what the frame shows.
- French first, warm and plain wording.
