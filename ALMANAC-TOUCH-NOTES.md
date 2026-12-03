# Almanac on touch: what changed (2026-12-01)

Nothing here could be run on a device where this was written. The pure rules are unit tested (926 test cases pass); the
engine glue compiles but was never played. The checks to do on the phone are at the bottom.

## What was wrong, and the fix

| Problem | Cause | Fix |
|---|---|---|
| The Almanac could not be used by touch | Its buttons and packets reacted to *hover* (`IsMouseOver()`), targets were 26 px, and on a centred dialog the hover test used screen coordinates instead of the dialog's | Buttons are found by where the finger went down and came up (>= 64 px), packets and zombie windows have no dead strips between them, hover uses dialog coordinates (`Mod/AlmanacTouch.*`, `Mod/Engine/AlmanacTouch.*`) |
| Long text ran out of its box | The text box was drawn as one unclipped string | The box is clipped; a text that does not fit scrolls (drag, wheel) with a thin scroll bar. A text that fits draws exactly as before |
| Text had no formatting | One colour for the whole body | New pages for all 49 plants and 33 zombies in `pvz-unnamed-pack/strings/en-corrections-zz-almanac.txt`; the 26 mod plants reformatted in `mod-almanac-en.txt` |
| Hold-for-info only on plants (in the seed chooser) | - | The same panel now opens in the Almanac for plants **and zombies**, and in the seed chooser for the zombies of the lawn preview. A quick tap still picks (or opens the Almanac page); a hold shows the panel and changes nothing |

## Page layout (strings)

```
{KEYWORD}Damage:{STAT} 20 {NORMAL}per pea     facts: label brown, number red
{SHORTLINE}                                     a small gap
{NORMAL}Sentences in blue-grey ...              body
{SHORTLINE}
{KEYWORD}Tip:{NORMAL} ...                       one practical line (plants)
```

`{NOCTURNAL}` (purple) marks "sleeps by day" and shadow state, `{AQUATIC}` (blue) water plants. Numbers come from the pack's
rules and the engine's tables; where the old Almanac and the code disagreed, the code won (`SOURCES-*.md`).
`strings/en-corrections-*.txt` load in alphabetical order and a later file wins, which is why the file is called `zz`.

## Also fixed on the way

- The seed chooser's hold panel tested `front() == '['` to see whether a plant had a page; a missing string comes back as
  `<Missing KEY>`, so the panel could show that. It now asks `PvzpStringListExists`.
- `tests/test_mod_almanac.cpp` counted the colour codes in its 420-character page limit; it now counts visible characters.

## Check on the phone

Run with the log visible (stderr). Lines look like:

```
PVZU almanac touch: down on plant 0 frame 398
PVZU almanac touch: panel plant 0 frame 412
PVZU almanac touch: lift plant 0 frame 431 hold (no change)
PVZU almanac touch: chooser down on zombie 3 frame 88
```

1. Almanac from the main menu: tap **Suburban Almanac** (plants, zombies) and **Close**, **Index**.
2. Tap a plant, tap a zombie: it picks on the lift. Hold for about 0.4 s: the big panel shows; lift: nothing changes.
3. A page with a long text (the Element-shroom, under "More plants"): drag the text up and down; the thin bar follows.
4. Seed chooser: tap a zombie of the preview (opens its page), hold one (panel).
5. Look at the colours of a few pages: facts line, gap, blue-grey body, tip.

If a page reads wrong, the fix is a line in `strings/en-corrections-zz-almanac.txt`; no code needs to change.
