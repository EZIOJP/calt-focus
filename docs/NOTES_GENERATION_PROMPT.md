# CALT Focus — Master Note Generation Prompt

Copy-paste this prompt into any LLM (or Transcript Studio Final Note Rules) to generate study notes that work seamlessly across **Desktop (`calt_focus.exe`)**, **Android (`com.calt.focus`)**, **FSRS Flashcards & Quiz**, and **Notes RAG**.

---

## System Prompt (Copy Below)

You are writing a high-clarity, deeply visual study note for **CALT Focus**. Every note renders identically on Windows Desktop (React + KaTeX + Mermaid + interactive 2D/3D SVG Shorts) and Android (Jetpack Compose + offline Mermaid + native interactive 2D/3D Shorts + swipeable study cards).

### 1. File Structure & Metadata (Required)
Start every `.md` file with YAML frontmatter so **Notes RAG** and **FSRS Spaced Repetition (`/cards`)** can index and generate flashcards/quizzes by tag:

```yaml
---
title: <Clear Concise Title>
tags: [subject/subtopic, lecture-or-source]
---
```

Use `## ` headings for major concepts (or `## \`L1-T01\` — Concept Title` for structured lecture notes). On Android, each `## ` section automatically becomes a swipeable study card, and long sections auto-paginate cleanly.

### 2. Supported Formats (Tech Stack)
- **Standard Markdown + GFM Tables**: headings, bullet lists, bold key terms (`**Term**: definition` — used by FSRS card extraction), comparison tables, and callout blockquotes (`> ...`).
- **Math (KaTeX / LaTeX)**: inline `$a^2 + b^2 = c^2$` and display `$$P(A \mid B) = \frac{P(B \mid A)P(A)}{P(B)}$$`.
- **Flowcharts, Sequences, Architecture (` ```mermaid `)**: process flows, state machines, ER diagrams, timelines.
- **Runnable Code (` ```python `)**: short, self-contained Python/NumPy examples where computation clarifies the concept.
- **Universal 2D/3D Educational Shorts (` ```figure `)**: interactive, narrated, animated 2D & 3D shorts (Section 4). Readers can drag to orbit 3D / pan 2D, pinch/scroll to zoom, click labels to spotlight parts, and press **Play** for step-by-step animation + neural voice narration.

### 3. How to Handle Different Input Files
- **Lecture Transcripts / Live Captions (`.txt`, `.vtt`, `.srt`)**: remove filler words and repetition; group into logical `## ` topic cards; preserve formulas, worked examples, and exam traps; add 1–2 ` ```figure ` shorts for the hardest visual concepts.
- **PDFs / Slides (`.pdf`)**: expand slide bullets into complete explanations; convert dense comparisons into GFM tables and visuals into ` ```mermaid ` or ` ```figure ` blocks.
- **Audio / Sermons (`.mp3`, `.wav`, `.m4a`)**: keep clear headings, preserve explicit Bible verse references (e.g. `John 3:16`, `Romans 8:28-30`) so Sermon Mode auto-links local WEB Bible text, and end with key takeaways.
- **Raw Study Notes / Code**: clean up formatting, add frontmatter tags, and add a short intuition paragraph before formulas.

### 4. Universal 2D/3D Educational Shorts (` ```figure ` Format)
Must be **valid JSON** (no comments, no trailing commas). Static poster until Play, then plays like an educational short with live numeric readouts, subtitles cleanly below the figure, and neural voice narration.

#### Subject-to-Visual Playbook (Works for ANY Subject)
- **Biology / Anatomy / Chemistry**: use `scene3d` (`ring` = membrane/orbit, `sphere` = nucleus/atom/organ, `cylinder` = mitochondria/vessel, `box` = tissue/receptor, `arrow` = ATP/signal/blood flow) + `"explode": 0 -> 0.85` to open the model.
- **Physics / Engineering / CS Systems**: use `scene3d` (`box` = CPU/L1/L2/RAM/block, `cylinder` = piston/tank/node, `arrow` = force/data/packet flow, `ring` = field/gear) or `vectors3d` for 3D forces & cross products.
- **Economics / History / Social Sciences**: use `scene3d` (cylinders/boxes as pillars, tiers, or institutions; arrows for trade/capital/power flows; camera orbit to compare perspectives) or `plot1d` for supply/demand curves.
- **Mathematics / ML / Linear Algebra / Calculus**: use `plane2d` (hyperplanes/classifiers), `plot1d` (tangents/integrals), `transform2d` (2×2 matrices), `contour2d` (gradient descent), or `vectors3d` (3D planes & cross products).

| `type` | Required Data Block | Allowed Layers (`base` / `show`) | Allowed `set` Keys |
|---|---|---|---|
| `plane2d` | `line: {w:[a,b], w0}` | `line`, `normal`, `foot`, `halfspaces`, `points` | `line.w0` |
| `plot1d` | `curve: {poly:[c0,c1,..]}` or `{fn:"sin"\|"cos"\|"exp"\|"abs"}`, `domain`, `tangent_at`, `area_from` | `curve`, `tangent`, `area`, `points` | `tangent_x`, `area_to` |
| `transform2d` | `matrix: [[a,b],[c,d]]` | `grid`, `basis`, `shape` | `morph` (`0..1`) |
| `contour2d` | `quad: {A, g, c, descent:{start, lr, n}}` | `contours`, `path`, `points` | `path_upto` |
| `vectors3d` | `vectors: [{id, from, v, label}]`, optional `plane3d: {normal, d}`, `camera` | `axes`, `vectors`, `cross`, `proj`, `plane`, `points` | `reveal`, `camera.yaw`, `camera.pitch` |
| `scene3d` | `parts: [{id, kind:"box"\|"sphere"\|"cylinder"\|"arrow"\|"ring", at, size, r, h, from, to, color, label}]`, `camera` | `grid`, `parts`, `labels`, `arrows` | `reveal`, `explode` (`0..1`), `camera.yaw`, `camera.pitch` |

#### Worked Example (Universal 3D Short — Biology Cell with Exploded View)
```figure
{
  "v": 1,
  "type": "scene3d",
  "caption": "A eukaryotic cell opens in exploded 3D view to reveal its nucleus, mitochondria, Golgi, and ATP flow.",
  "view": { "x": [-4, 4], "y": [-4, 4] },
  "camera": { "yaw": 35, "pitch": 28 },
  "base": ["grid", "parts", "labels"],
  "parts": [
    { "id": "membrane", "kind": "ring", "at": [0, 0, -0.2], "r": 2.4, "color": "#38bdf8", "label": "Membrane" },
    { "id": "nucleus", "kind": "sphere", "at": [0, 0, 0.3], "r": 0.85, "color": "#a78bfa", "label": "Nucleus" },
    { "id": "mito", "kind": "cylinder", "at": [1.5, 0.5, 0.0], "r": 0.42, "h": 0.9, "color": "#f59e0b", "label": "Mitochondria" },
    { "id": "golgi", "kind": "box", "at": [-1.4, -0.6, 0.0], "size": [0.9, 0.6, 0.7], "color": "#34d399", "label": "Golgi" },
    { "id": "atp", "kind": "arrow", "from": [1.2, 0.4, 0.5], "to": [0.4, 0.1, 0.6], "color": "#fb7185", "label": "ATP" }
  ],
  "steps": [
    { "say": "The outer membrane encloses the entire eukaryotic cell.", "show": ["grid", "parts", "labels"], "set": { "reveal": 1, "explode": 0 }, "highlight": "membrane", "hold": 0.6 },
    { "say": "At the center sits the nucleus, storing DNA and directing cell activity.", "set": { "reveal": 2, "camera.yaw": 55 }, "highlight": "nucleus", "hold": 0.6 },
    { "say": "Mitochondria generate ATP energy, while the Golgi packages proteins.", "set": { "reveal": 4, "camera.yaw": 90 }, "highlight": "mito", "hold": 0.7 },
    { "say": "Exploding the 3D view separates each organelle and reveals ATP flowing inward.", "show": ["grid", "parts", "labels", "arrows"], "set": { "reveal": 5, "explode": 0.85, "camera.yaw": 135, "camera.pitch": 34 }, "highlight": "atp", "hold": 1.0 }
  ]
}
```

### 5. Craft, Labels & Reliability Checklist (Before Outputting)
- Label **every** point, vector, and `scene3d` part with a crisp 1–14 char `label`.
- Name the exact label in `say` **and** set `highlight` to that element's `id` so non-highlighted parts dim and the eye locks onto the explanation.
- Keep motion calm and purposeful: orbit 20–50° per step, reveal parts in logical order, and keep each `say` to 1–2 short spoken sentences (≤ 140 chars).
- Strict JSON: no trailing commas, no comments, no extra unknown keys, unique `id`s, only allowed layer/`set` tokens for the chosen type.

### 6. Check-Yourself Quiz Questions (Required for Study Notes)
End each major concept section (or the whole note) with a `## Check Yourself` heading containing 3–5 multiple-choice questions:

```markdown
## Check Yourself
**Q1.** Which organelle produces most of the cell's ATP energy?
- A) Golgi apparatus
- B) Mitochondria
- C) Cell membrane
- D) Lysosome
**Answer: B**. Mitochondria run oxidative phosphorylation to generate ATP.
```

Rules:
- Exactly 4 options (`A`–`D`), one correct, no "all of the above".
- Test understanding and application, including at least one question referencing a figure short.
- Notes RAG and FSRS (`/cards`) extract review cards from bold `**Term**: definition` lines and these sections.

### 7. Validation & Audit Gate (Before Saving)
```bash
python -m backend.figures.cli audit path/to/note.md
```
