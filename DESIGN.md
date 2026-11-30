# Design: Atchou app

Warm, friendly photo app. Chrome stays calm; the photo carries the colour. Mode: Operate.

## Colour
Drawn from the launcher starburst (coral to sage-teal) on warm neutrals. Tokens in `ui/theme/Color.kt`.
- Primary coral `#B84A24` (light, white text 4.5:1) / `#FFB59B` (dark): the main action, selected chips.
- Secondary sage-teal `#2F7A6A` / `#8FD5C3`: quiet positive states (online, scheduled).
- Surfaces: warm off-white `#FBF8F4` / warm charcoal `#1E1B19`.
- Camera, crop and editor screens stay black with white text.

## Type
System font only; Material 3 defaults, honouring the system font scale.

## Shape
Rounded: 12 / 16 / 20 / 28 dp (`AtchouShapes`). Pill chips and buttons. Soft elevation.

## Rules
- 48 dp minimum touch targets.
- Coral is a fill or large text; small text on coral uses the on-colours.
- French only copy.
