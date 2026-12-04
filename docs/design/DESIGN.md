# Beside — Mobile Design System

> Design direction: quiet intelligence, optical precision, human warmth.

## 1. Reference and design intent

The approved reference is the original ivory-and-charcoal Beside screen with a fine-fibred abstract iris, lowercase `beside.` wordmark, availability indicator, listening message, small waveform and three bottom controls. It is the visual source of truth. Preserve its composition, colour relationships and restrained character. Refine rather than redesign.

Beside is a voice-first assistive mobile application. It should feel like a real, carefully designed everyday companion, not a chatbot, a futuristic machine or an AI-generated concept. The iris is its signature visual asset; the interface around it should remain quiet.

## 2. Visual principles

- Warm, flat ivory surfaces; near-black typography; muted grey-green accents.
- Optical and organic detail concentrated in the iris, not scattered across the interface.
- Generous negative space, precise alignment and clear visual hierarchy.
- Thin outlines, simple line icons and restrained use of circular controls.
- No ornamental cards or decorative elements without a functional purpose.
- Preserve the simplicity of the reference even when adding functionality.

## 3. Colour tokens — locked palette

Keep the original colour combination. Do not introduce additional brand hues or replace the existing palette with a more saturated one.

| Token | Hex | Application |
|---|---|---|
| `background` | `#F3F1EB` | Main flat warm ivory surface |
| `foreground` | `#171917` | Wordmark, primary text, primary control |
| `text-secondary` | `#555B53` | Secondary text and readable control labels |
| `iris-base` | `#252B26` | Dark charcoal-green iris disc |
| `iris-pupil` | `#111411` | Matte pupil |
| `muted` | `#858B83` | Decorative waveform and subdued accents |
| `iris-fibre-light` | `#A8B5A1` | Fine, selectively illuminated iris fibres |
| `iris-fibre-mid` | `#879787` | Mid-tone radial fibres |
| `iris-fibre-dark` | `#586B59` | Dark radial detail |
| `border` | `#C8CBC4` | Subtle circular outlines and dividers |
| `available` | `#76896C` | Small availability indicator |

The background hex is confirmed from the reference screenshot. Other tokens retain the original proposed design palette; the compressed reference is not a precise colour proof. Use the muted tones primarily for decoration and verify text/control contrast before implementation.

## 4. Typography

Use a clean, neutral sans-serif with natural proportions. Inter is a practical starting point; the exact font in the screenshot is not established.

| Role | Suggested size | Weight |
|---|---|---|
| Wordmark | 30–34sp | 700–750 |
| Interaction status | 24–28sp | 500–600 |
| Supporting message | 15–16sp | 400 |
| Availability label | 11–12sp | 500, spaced capitals |
| Control labels | 14–16sp | 500 |

Keep `beside.` lowercase, with its full stop and tight letter spacing. Use sentence case for conversational messages. Avoid oversized marketing headlines, futuristic typefaces and excessive tracking outside the availability label. Respect system font scaling.

## 5. Primary screen composition

Design a native portrait mobile screen, not a landing page or a rendered phone mockup. Use a flexible layout that respects safe areas and adapts to different screen heights.

From top to bottom:

1. **Header:** left-aligned `beside.` wordmark and a small outlined circular menu button on the right.
2. **Availability:** small muted sage dot followed by `AVAILABLE`, aligned to the wordmark.
3. **Negative space:** retain the spacious separation between header and iris.
4. **Optical iris:** centred horizontally, approximately 55–60% of the usable screen width. A very fine, low-contrast outer circle surrounds the dark disc.
5. **Status:** centred `I'm listening.` directly beneath the iris.
6. **Supporting text:** `Tell me what you need.`
7. **Waveform:** short, understated row of thin vertical bars in muted grey-green.
8. **Controls:** three evenly distributed actions: Camera, Speak, End. The centre microphone is filled near-black and visually dominant. The side controls are outlined, with matching thin line icons.
9. **Bottom safe area:** keep all controls clear of native system navigation.

### Layout measurements (starting points, not rigid coordinates)

- Horizontal screen inset: 24–28dp.
- Iris outer ring: approximately 110–114% of the iris disc diameter.
- Pupil diameter: approximately 27–30% of the iris disc diameter.
- Side control circles: 56–64dp; primary control: 68–76dp.
- Icon strokes: approximately 1.5–2dp; decorative borders: approximately 1dp.
- Icon-to-label spacing: 8dp.
- Keep the interaction cluster and bottom controls visually separate.

Use the original reference as a proportional guide. These measurements are implementation suggestions, not pixel-exact values recovered from the screenshot.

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

Preserve the original iris size, colours and quiet, graphic quality. Improve it through finer linework, subtle irregularity and coherent radial flow. It should resemble a precision optical engraving or a generative print, not a realistic biological eye. Keep the pupil dark and the overall silhouette clean. Do not add metallic rings, gloss, light reflections, neon segments, eyelashes, skin, lens flares or prominent 3D depth.

Prefer deterministic vector or procedural rendering (SVG, Canvas or a native drawing layer) so the visual can animate consistently instead of relying on a static generated image. The exact rendering technology depends on the app's frontend stack.

### Interaction states

| State | Iris behaviour | Accessible status example |
|---|---|---|
| Idle | Almost static; subtle optional movement | `Ready when you are.` |
| Listening | Gentle radial response to incoming sound | `I'm listening.` |
| Processing | Restrained, slow movement along the fibres | `One moment.` |
| Speaking | Small radial movements driven by speech amplitude | `Beside is speaking.` |
| Visual assistance | Subtle optical focusing motion | `Looking at your surroundings.` |
| Unavailable/error | Return to a quiet, static iris | Clear explanation and recovery action |

These motion behaviours are proposed, since the approved reference is a static listening-state image. Do not use rapid pulsing, whole-disc bouncing or conspicuous breathing effects. Keep motion small and coherent with the radial anatomy. Provide a reduced-motion alternative.

## 7. Components and interaction

- **Primary control:** flat near-black circular button, ivory line microphone icon and visible text label.
- **Secondary controls:** transparent ivory circular buttons, subtle outlines, near-black line icons and visible labels.
- **Menu:** small outline circle with simple menu icon; provide an accessible name and adequate hit area.
- **Waveform:** compact, restrained visual feedback; avoid turning it into a large graphic.
- **Status:** clear conversational text; communicate actual system state rather than decorative activity.
- **Icons:** use one consistent outline icon family with matching stroke widths and optical sizing.

The reference shows the `Speak` label in a listening state. Retain that visual arrangement, but in production ensure the label and accessible action describe what pressing the microphone actually does (e.g., start listening or pause listening). Do not imply an action different from the control's behaviour.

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
- No changing the original palette, wordmark, iris proportions or screen composition without approval.
- No making functional controls hard to identify in pursuit of minimalism.

## 11. Design acceptance checklist

- [ ] Matches the original approved reference in palette and composition.
- [ ] Iris retains its dark, fine-lined, abstract optical appearance.
- [ ] The screen looks like a deliberately designed native mobile product.
- [ ] Primary actions and current interaction state are immediately clear.
- [ ] Text remains readable and controls remain accessible with larger fonts.
- [ ] Motion is restrained, functional and optional.
- [ ] No generic AI visual tropes have been introduced.

**Design rule:** If an addition does not improve identity, usability or accessibility, leave it out.
