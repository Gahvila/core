# GahvilaCore UI Design Guide

This file is the canonical UI specification for all player-facing dialogs, BossBars, ActionBars, and chat messages across GahvilaCore (`common`, `velocity`, `paper`, `minestom`).

All new UI work and redesigns **must** match the visual language established in commit `dc4fbd2004185f8878d729481de1e28a85db5f7f` (`PrefixMainDialog`, `PrefixTypeDialog`, `PrefixColorDialog`, `MusicDialogMenu`, `MusicManager`, `TeleportCommands`, and `Essentials`).

---

## 1. Core Philosophy

- **Vanilla-first & minimal:** Rely on native Minecraft Dialog layout, crisp whitespace, bold white typography, and standard semantic colors. Avoid visual noise.
- **Low-noise:** Do not attach emojis, decorative borders, ASCII boxes, or `<gold>` headers to titles, text buttons, or chat replies.
- **Functional glyphs only:** Symbols (`♪`, `⏹`, `⏯`, `-`, `+`, `⚙`, `<`, `>`) are compact replacements for text inside `20px` square icon buttons—never ornaments added beside normal text labels.
- **Finnish-first copy:** Player-facing UI text and command feedback are concise, natural, informal Finnish (`"Sulje valikko"`, `"Ei oikeuksia."`, `"Valitse alta väri minkä haluat itsellesi käyttöön:"`). Admin/debug/console messages may be English or concise Finnish.

---

## 2. Color & Typography Palette

Use Adventure **MiniMessage** via `MiniMessageUtils.toMM(...)` (or `toUndecoratedMM(...)` when italic default must be suppressed).

| Role | MiniMessage | Examples from `dc4fbd2` |
|---|---|---|
| Primary text, titles, primary buttons | Default white (`<white>` / uncolored), `<b>...</b>` for titles & primary actions | `<b>Prefix \| Päävalikko</b>`, `<b>Prefixin valinta</b>` |
| Dynamic values, highlights, page/mode badges | `<yellow>` | `<yellow>1</yellow>`, `<yellow>/music</yellow>`, `<yellow>Asetukset</yellow>` |
| Secondary text, subtitles, hints, muted controls, durations | `<gray>` | `<gray>Artisti</gray>`, `<gray><b><</b>`, `<gray>Säännöt...</gray>` |
| Structural punctuation (brackets, slashes) | `<dark_gray>` | `<dark_gray>(<yellow>1</yellow><dark_gray>/</dark_gray><yellow>5</yellow><dark_gray>)</dark_gray>` |
| Positive / ON / increase / accept / next | `<green>` | `<green>päällä`, `<green>+`, `<green><b>></b>`, `<green><b>Hyväksy</b>` |
| Negative / OFF / decrease / stop / decline / paused | `<red>` | `<red>pois päältä`, `<red>-`, `<red>⏹`, `<red>Lopeta toisto`, `<red><b>Kieltäydy</b>` |
| Active playback accent | `<aqua>` | Active `<aqua>⏯`, active BossBar `<aqua>Author - Title</aqua>` |
| TPA request accent | `<#85FF00>` | `<#85FF00>30 sekuntia</#85FF00>`, `<#85FF00>TPA-pyynnön</#85FF00>` |

### Strictly Avoid
- `<gold>` dialog titles or rainbow-colored button bars (`<gold>`, `<light_purple>`, `<aqua>` used purely as button decoration).
- Emojis in dialog titles (`🎵`, `💿`, `📜`, etc.) or before normal text button labels (`🏠 Päävalikko`, `⚙ Asetukset` on wide buttons).
- Custom boxed ASCII banners or chat prefixes like `[Gahvila] »` / `[Musiikki]`.

---

## 3. Dialog Structure & Conventions

### Titles
Use one of the two standard formats from `dc4fbd2`:

1. **Hierarchical / multi-view menu:** `<b>Feature | View</b>`
   - `<b>Prefix | Päävalikko</b>`
   - `<b>Prefix | Prefixin valinta</b>`
   - `<b>Prefix | Värin valinta</b>`
2. **Single-feature / paged / modal-state menu:** `<b>Feature</b>` + optional counter/state tag
   - `<b>Musiikkivalikko</b> <dark_gray>(<yellow>1</yellow><dark_gray>/</dark_gray><yellow>5</yellow><dark_gray>)</dark_gray>`
   - `<b>Musiikkivalikko</b> <dark_gray>(<yellow>Asetukset</yellow><dark_gray>)</dark_gray>`
   - `<b>Musiikkivalikko</b> <dark_gray>(<yellow>Radio</yellow><dark_gray>)</dark_gray>`
   - `<b>Vanillamusiikki</b>`

Never put emojis or `<gold>` in dialog titles.

### Body & Divider
- Add one `plainMessage` / `VelocityDialogHelper.plainBody` entry per logical line; keep body blocks short (typically 1–4 lines).
- Standard horizontal divider separating preview/status info from prompts or buttons (**exactly 43 spaces inside `<st>...</st>`**):
  ```java
  private static final String DIVIDER_MM = "<st>                                           </st>";
  ```
- **Live preview pattern** (from `Prefix*Dialog`):
  1. Intro line: `"Tällä hetkellä <thing> näyttää tältä:"`
  2. Rendered preview line
  3. `DIVIDER_MM`
  4. Prompt line (on picker screens): `"Valitse alta <thing> minkä haluat itsellesi käyttöön:"`

### Button Widths & Column Grids
Stick to the three standard button tiers:

| Tier | Width | Columns | Label style | Use case |
|---|---|---|---|---|
| **Primary / List** | `150` | `1` or `2` | `<b>Action</b>`, `<u>Track</u>` (lists), `<red>Stop Action` (destructive) | Root menus, single-column lists, actions |
| **Choice / Cosmetic Grid** | `75` | `4` | `<b>Option</b>`, or `<color>Name` / `<gradient:...>Name` | Prefixes, colors, particles, unlocked perks |
| **Compact Icon Grid** | `20` | `7`–`8` | Single glyph (`♪`, `⏹`, `⏯`, `-`, `+`, `⚙`, `<`, `>`) | Dense pickers, transport toolbars |

**Grid & layout stability rules:**
- Always pad incomplete final pages in compact icon grids with blank `width = 20` `" "` buttons so bottom navigation controls never jump vertically between pages.
- Keep dynamic body blocks above buttons at a fixed line count and pixel-clamped width so buttons never shift during live refreshes.

### Tooltips
Keep hover tooltips short, scannable, and separated by `<br>`:
```
Title (plain white, or <b>Title</b>)
<gray>Secondary info (e.g. artist / description)</gray>
<b>03:24</b>   or   <gray>Äänenvoimakkuus:</gray> <yellow>5</yellow><gray>/</gray><yellow>10</yellow>
```
Do **not** add boilerplate `"Klikkaa avataksesi..."` / `"Klikkaa valitaksesi..."` lines when the action is already obvious from context.

### Footer (`exitButton`)
- Always `width = 150` (the default dialog footer button width) in **plain white text**—never `<red>Sulje` or narrow `50`–`80px` buttons.
- **Root dialog:** `Component.text("Sulje valikko")`
- **Sub-dialog:** `toMM("Päävalikko")` (or `toMM("◀ <b>Takaisin</b>")` only when returning to an intermediate level rather than the root). Place navigation back to the parent/main menu in the `exitButton` slot—do not duplicate an extra back button inside the main grid.

### Forms & Settings (`DialogInput`)
When a screen edits multiple settings at once (like `MusicDialogMenu.createSettingsDialog` in `dc4fbd2`), prefer native Minecraft dialog inputs (`bool`, `singleOption`, `numberRange`, `text`) with plain Finnish labels (`Component.text("Radiotila")`) and a `NoticeDialog` with a single `width = 150` `Päävalikko` button that reads the inputs and returns to the main screen—rather than chains of click-to-cycle buttons.

### After-Action & Closing
- Dialogs that stay open while clicking buttons should use `WAIT_FOR_RESPONSE` (Paper) or `DialogAction.NONE` with an immediate packet re-send (Velocity).
- Closing a dialog must leave the client with no stuck overlay (send closing `NoticeDialog` with `DialogAction.CLOSE` if needed, followed by `clearDialog`).

---

## 4. BossBars & ActionBars

- **BossBar style (from `MusicManager` in `dc4fbd2`):**
  - Playing: `<aqua>Author - Title</aqua>`, `BossBar.Color.BLUE`, `BossBar.Overlay.PROGRESS`
  - Paused: `<red>Author - Title</red>`, `BossBar.Color.RED`, `BossBar.Overlay.PROGRESS`
  - Loading placeholder: `"Ladataan..."`
- Keep BossBars and ActionBars focused on live state/content without decorative emoji chains or boxed wrappers.

---

## 5. Chat Messages & Command Feedback

- **No global chat prefix:** Normal command feedback does **not** start with `[Gahvila] »` or `[Feature]`.
- **Direct Finnish sentences ending with a period:**
  - Highlight parameters/targets with `<yellow>...</yellow>`:
    - `"Asetit nopeuden <yellow>" + speed + "</yellow> itsellesi."`
    - `"<white>Laitoit kappaleen <yellow>" + title + "</yellow> <white>soimaan."</white>"`
    - `"Äänenvoimakkuus asetettu: <yellow>" + volume + "</yellow>."`
  - Boolean toggles use `<green>päällä` / `<red>pois päältä`:
    - `"Lentotila: <green>päällä"` / `"Lentotila: <red>pois päältä"`
  - Short plain status & error replies:
    - `"Ei oikeuksia."`, `"Kelvoton nimi."`, `"Pysäytetty."`, `"Olet nyt afk."`, `"Teleporttasit spawnille."`
- **Multi-line interactive chat prompts (TPA pattern from `TeleportCommands`):**
  - Left border `| `, `#85FF00` accent for player names, durations, and request type.
  - Action lines use clickable `<green><b>Hyväksy</b>` and `<red><b>Kieltäydy</b>` with matching `<green>Klikkaa hyväksyäksesi</green>` / `<red>Klikkaa kieltäytyäksesi</red>` hover tooltips.
- **Clickable command hints:**
  - Wrap with `<hover:show_text:'...'><click:run_command:'...'>...</click></hover>` and highlight the command in `<yellow>`.

---

## 6. Multi-Module Implementation Rules

- **MiniMessage escaping:** Always escape user input, player names, and external song/album metadata before concatenating into MiniMessage strings (e.g., `MiniMessage.miniMessage().escapeTags(...)`).
- **Velocity (`velocity`):** Use `VelocityDialogHelper` (`plainBody`, `customButton`, `commandButton`, `closeButton`, `multiAction`, `sendDialog`, `closeDialog`) and `DynamicCustomAction` keys under namespace `"gahvila"` (handled in `VelocityDialogClickListener`) or `/feature click ...` commands.
- **Paper & Minestom (`common`, `paper`, `minestom`):** Whenever Paper and Minestom share a dialog UI, define all shared titles, divider strings, messages, column counts, and button widths in a `*UiSpec` class in `common` (following `ParticleUiSpec`).

---

## 7. Reference Templates

### A. Root Menu (2-Column)
```java
List<DialogBody> bodies = List.of(
        VelocityDialogHelper.plainBody(toMM("Tällä hetkellä <thing> näyttää tältä:")),
        VelocityDialogHelper.plainBody(toMM(previewMm)),
        VelocityDialogHelper.plainBody(toMM("<st>                                           </st>"))
);
List<ActionButton> buttons = List.of(
        VelocityDialogHelper.customButton(toMM("<b>Valinta 1</b>"), Component.empty(), 150, "feature/sub1"),
        VelocityDialogHelper.customButton(toMM("<b>Valinta 2</b>"), Component.empty(), 150, "feature/sub2")
);
Dialog dialog = VelocityDialogHelper.multiAction(
        toMM("<b>Ominaisuus | Päävalikko</b>"),
        bodies,
        buttons,
        VelocityDialogHelper.closeButton(Component.text("Sulje valikko")),
        2
);
```

### B. Choice Grid (4-Column, `width = 75`)
```java
List<DialogBody> bodies = List.of(
        VelocityDialogHelper.plainBody(toMM("Tällä hetkellä <thing> näyttää tältä:")),
        VelocityDialogHelper.plainBody(toMM(previewMm)),
        VelocityDialogHelper.plainBody(toMM("<st>                                           </st>")),
        VelocityDialogHelper.plainBody(toMM("Valitse alta <thing> minkä haluat itsellesi käyttöön:"))
);
// Each choice button: width = 75, label = toMM("<b>" + optionName)
Dialog dialog = VelocityDialogHelper.multiAction(
        toMM("<b>Ominaisuus | Valinta</b>"),
        bodies,
        choiceButtons,
        VelocityDialogHelper.customButton(toMM("Päävalikko"), Component.empty(), 150, "feature/main"),
        4
);
```

### C. Compact Icon Grid (`width = 20`, 7–8 Columns)
```java
// Pad incomplete page to COLUMNS * ROWS with width = 20 blank " " buttons
// Bottom toolbar row: 20px icon buttons (<red>⏹, <aqua>⏯/<red>⏯, <red>-, <green>+, ⚙, <gray><b><, <green><b>>)
// Title: toMM("<b>Ominaisuus</b> <dark_gray>(<yellow>" + (page + 1) + "</yellow><dark_gray>/</dark_gray><yellow>" + totalPages + "</yellow><dark_gray>)</dark_gray>")
// Exit button: width = 150, plain white "Sulje valikko"
```

---

## 8. Pre-Change UI Checklist

Before finishing any UI change, verify:
1. Title uses `<b>Feature | View</b>` or `<b>Feature</b> <dark_gray>(...)</dark_gray>` with no emojis and no `<gold>`.
2. Preview/info body blocks end with `<st>                                           </st>` before prompts/buttons.
3. Button widths match the 3 tiers (`150` primary/list, `75` choice grid, `20` compact icon grid).
4. Footer `exitButton` is `width = 150` in plain white (`Sulje valikko` on root, `Päävalikko` / `◀ <b>Takaisin</b>` on sub-screens).
5. Incomplete compact grids are padded so controls never shift when paging or refreshing.
6. All player-facing strings are concise Finnish and dynamic text is MiniMessage-escaped.
