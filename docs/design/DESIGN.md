# Beside — Mobile Design System

> Design direction: quiet intelligence, optical precision, human warmth.

## 1. Reference and design intent

Owner update — 2026-12-04: the newly supplied symbol, main-screen composition and detailed iris supersede conflicting parts of the earlier reference. Use the original symbolic logo beside capitalized `Beside.`, separated by a fine vertical rule, a neutral off-white surface, dark intricate flowing threads, a smaller pupil, availability, quiet waveform and three circular controls. These new references are the visual source of truth; the implementation remains native Compose. A rendered phone shell, iOS status graphics and fake listening state are not app content.

Beside is a voice-first assistive mobile application. It should feel like a real, carefully designed everyday companion, not a chatbot, a futuristic machine or an AI-generated concept. The iris is its signature visual asset; the interface around it should remain quiet.

## 2. Visual principles

- Neutral, flat off-white surfaces; near-black typography; muted grey-green accents.
- Optical and organic detail concentrated in the iris, not scattered across the interface.
- Generous negative space, precise alignment and clear visual hierarchy.
- Thin outlines, simple line icons and restrained use of circular controls.
- No ornamental cards or decorative elements without a functional purpose.
- Preserve the simplicity of the reference even when adding functionality.

## 3. Colour tokens — locked palette

Keep this newly approved colour combination. Do not introduce additional brand hues or replace the existing palette with a more saturated one.

| Token | Hex | Application |
|---|---|---|
| `background` | `#F4F3F1` | Main flat neutral off-white surface |
| `foreground` | `#171917` | Wordmark, primary text, primary control |
| `text-secondary` | `#555B53` | Secondary text and readable control labels |
| `iris-base` | `#171B19` | Dark charcoal-green iris disc |
| `iris-pupil` | `#080C0A` | Matte pupil |
| `muted` | `#858B83` | Decorative waveform and subdued accents |
| `iris-fibre-light` | `#ADB4AE` | Fine, selectively illuminated iris fibres |
| `iris-fibre-mid` | `#89958D` | Mid-tone radial fibres |
| `iris-fibre-dark` | `#526158` | Dark radial detail |
| `border` | `#C8CBC4` | Subtle circular outlines and dividers |
| `available` | `#637469` | Small availability indicator |

The updated neutral background and restrained charcoal/fibre palette follow the new references; compressed images are not precise colour proofs. The flat symbol remains its original charcoal #252B26. Use the muted tones primarily for decoration and verify text/control contrast before implementation.

## 4. Typography

Use a clean, neutral sans-serif with natural proportions. Inter is a practical starting point; the exact font in the screenshot is not established.

| Role | Suggested size | Weight |
|---|---|---|
| Wordmark | 30–34sp | 700–750 |
| Interaction status | 24–28sp | 500–600 |
| Supporting message | 15–16sp | 400 |
| Availability label | 11–12sp | 500, spaced capitals |
| Control labels | 14–16sp | 500 |

Use capitalized `Beside.` with its full stop and tight letter spacing, as shown in the updated screen. The supplied symbol retains its proportions. At enlarged type or compact widths, place the wordmark on its own line below the symbol/menu row so font scaling never squeezes out controls. Use sentence case for conversational messages. Avoid oversized marketing headlines, futuristic typefaces and excessive tracking outside the availability label. Respect system font scaling.

## 5. Primary screen composition

Design a native portrait mobile screen, not a landing page or a rendered phone mockup. Use a flexible layout that respects safe areas and adapts to different screen heights.

From top to bottom:

1. **Header:** supplied symbolic logo, fine vertical separator and `Beside.` wordmark on the left; outlined circular menu on the right. The symbol is decorative beside the accessible wordmark, avoiding duplicate announcements.
2. **Availability:** small muted sage dot followed by `AVAILABLE`, aligned to the wordmark.
3. **Negative space:** retain the spacious separation between header and iris.
4. **Optical iris:** centred horizontally, approximately 58–60% of the usable screen width. A very fine, low-contrast outer circle surrounds the dark disc.
5. **Status:** centred actual authorized state directly beneath the iris. The reference listening message applies only to implemented speech input; the current capture shell says `Ready when you are.` or its genuine session/camera status.
6. **Supporting text:** truthful supporting copy from the existing authorization boundary; do not imply speech recognition or scene understanding.
7. **Waveform:** short, understated row of thin vertical bars in muted grey-green.
8. **Controls:** three evenly distributed actions: Camera, Speak, End. The centre control is filled near-black and visually dominant; its icon must reflect its implemented action. The side controls are outlined, with matching thin line icons.
9. **Bottom safe area:** keep all controls clear of native system navigation.

### Layout measurements (starting points, not rigid coordinates)

- Horizontal screen inset: 24–28dp.
- Iris outer ring: approximately 108–109% of the iris disc diameter.
- Pupil diameter: approximately 20–21% of the iris disc diameter.
- Side control circles: 56–64dp; primary control: 68–76dp.
- Icon strokes: approximately 1.5–2dp; decorative borders: approximately 1dp.
- Icon-to-label spacing: 8dp.
- Keep the interaction cluster and bottom controls visually separate.

Use the updated main-screen reference as a proportional guide. These measurements are implementation suggestions, not pixel-exact values recovered from the screenshot.

## 6. Signature element — the Beside iris

The iris is an abstract optical structure, not a photograph of an eye and not a generic AI orb.

### Anatomy

- A perfectly circular, flat, dark charcoal-green disc.
- An uninterrupted, matte near-black central pupil.
- Numerous exceptionally fine radial fibres stretching from the pupil toward the edge.
- Slightly curved and irregular fibre paths, with natural variation in length, brightness and spacing.
- Muted grey-green detail that remains subordinate to the dark base.
- A restrained dark rim and one thin, low-contrast outer outline.

### Refinement rules

Follow the new detailed iris for a smaller matte pupil, denser fine charcoal thread structure, varied radial spans and coherent irregular curvature. Preserve quiet graphic character and a clean circular silhouette. It should resemble a precision optical engraving or a generative print, not a realistic biological eye. Keep the pupil dark and the overall silhouette clean. Do not add metallic rings, gloss, light reflections, neon segments, eyelashes, skin, lens flares or prominent 3D depth.

Prefer deterministic vector or procedural rendering (SVG, Canvas or a native drawing layer) so the visual can animate consistently instead of relying on a static generated image. The current native hybrid renderer uses 1600 seeded fibres with 19 radial samples, a shared angular flow field and shorter branching spans. A bounded procedural underweave cache holds 1536 resting fibres; 64 live fibre paths change curvature/tension/luminance in four draw batches. The cached layer is fixed, with no whole-image transform. The circumference, center and pupil remain fixed. This replaces the prior 540 uniformly spaced cubic fibres; no static image is animated as a whole.

### Interaction states

| State | Iris behaviour | Accessible status example |
|---|---|---|
| Idle | Almost static; subtle optional movement | `Ready when you are.` |
| Listening | Gentle radial response to incoming sound | `I'm listening.` |
| Processing | Restrained, slow movement along the fibres | `One moment.` |
| Speaking | Small radial movements driven by speech amplitude | `Beside is speaking.` |
| Visual assistance | Subtle optical focusing motion | `Looking at your surroundings.` |
| Unavailable/error | Return to a quiet, static iris | Clear explanation and recovery action |

Listening/processing/speaking behaviours remain development previews only until real audio/model states exist. Production maps only idle, camera-confirmed, paused and unavailable states. Motion stops when reduced motion is selected, the system disables animators, or the app is backgrounded; pause/error relax into a static drawing. Do not use rapid pulsing, whole-disc bouncing or conspicuous breathing effects. Keep motion small and coherent with the radial anatomy. Provide a reduced-motion alternative.

## 7. Components and interaction

- **Primary control:** flat near-black circular button, ivory line microphone icon and visible text label.
- **Secondary controls:** transparent ivory circular buttons, subtle outlines, near-black line icons and visible labels.
- **Menu:** small outline circle with simple menu icon; provide an accessible name and adequate hit area.
- **Waveform:** compact, restrained visual feedback; avoid turning it into a large graphic.
- **Status:** clear conversational text; communicate actual system state rather than decorative activity.
- **Icons:** use one consistent outline icon family with matching stroke widths and optical sizing.

The reference shows `Speak` in a listening state. Preserve its three-control composition while using actual Start/Pause/Resume actions and matching play/pause icons in this capture shell. Future audio implementation may adopt microphone/Speak only when supported. The static waveform is decorative and does not claim audio amplitude.

`AVAILABLE` must reflect a real readiness state. Provide explicit microphone and camera activity feedback when those sensors are active.

## 8. Accessibility requirements

The visual design must never be the only way to operate Beside.

- Support VoiceOver and TalkBack with accessible names, roles, states and predictable focus order.
- Use minimum touch targets of 48dp on Android and 44pt on iOS, including the header menu.
- Target WCAG AA contrast: 4.5:1 for ordinary text, 3:1 for large text and relevant interactive visual boundaries/icons.
- Maintain layout and control reachability with enlarged system text.
- Provide spoken and/or haptic feedback for important state changes; avoid unnecessary interruptions.
- Do not rely exclusively on iris motion, waveform, colour or position to communicate status.
- Support reduced motion and meaningful sensor/permission feedback.
- Test with blind and low-vision users; visual fidelity alone is not evidence of accessibility.

## 9. Extend the visual language to other screens

Use the same warm ivory surface, near-black text, line icon family and restrained accents for onboarding, permissions, settings and any other required screens. Preserve predictable navigation and use plain rows or simple dividers where appropriate instead of card-heavy layouts. Use iris-derived visual motifs only where meaningful. Do not invent features or screens simply to fill the design.

## 10. Strict anti-patterns

- No purple or electric-blue AI gradients, neon, glassmorphism or glowing orbs.
- No realistic eyeballs, robotic eyes, sci-fi HUDs or surveillance-camera styling.
- No glossy highlights, prominent shadows, 3D render effects or decorative particles.
- No sparkles, robot mascots, generic chatbot banners or unnecessary rounded cards.
- No unapproved departures from the newly approved symbol, composition or iris direction.
- No making functional controls hard to identify in pursuit of minimalism.

## 11. Design acceptance checklist

- [ ] Matches the updated owner references in palette and composition, with truthful state/action substitutions.
- [ ] Iris retains its dark, fine-lined, abstract optical appearance.
- [ ] The screen looks like a deliberately designed native mobile product.
- [ ] Primary actions and current interaction state are immediately clear.
- [ ] Text remains readable and controls remain accessible with larger fonts.
- [ ] Motion is restrained, functional and optional.
- [ ] No generic AI visual tropes have been introduced.

**Design rule:** If an addition does not improve identity, usability or accessibility, leave it out.

## 12. Symbol assets and validation

The supplied alpha silhouette is traced into native header/adaptive/themed launcher vectors with uniform scaling only. Five components and original proportions are preserved; no new symbol is generated. [Provenance and measured silhouette overlap](../../data/manifests/brand-symbol.json) records source hash, trace tolerance and output hashes. The raster source stays outside Git. Android minSdk 26 uses the adaptive asset; API 33+ also has a monochrome layer. See [implementation/validation](../ui-refinement.md) for actual app captures, internal-animation pixel checks and pending device/accessibility/performance acceptance.
