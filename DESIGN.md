# Design

How lmnaide Calendar looks, behaves and speaks, and why. Read this before changing UI. When code and this document disagree, fix one of them.

## Direction

**Google Calendar's Material 3, made functional rather than flashy.** The app should feel at home next to Google's own apps on a Pixel. Use Google's colors, type, shapes and patterns, and don't invent a visual language. Only one element is allowed to be expressive: the seasonal month banners in Schedule view. Everything else stays quiet so that the events supply the color.

The project started out styled after T3 Chat (a magenta accent, plum-tinted neutrals, a sidebar with a "New event" button). That looked too bland next to the system, so it moved to Google's style. Don't bring the T3-era styling back.

Settings → Appearance also offers optional named themes (Material You, Lemonade, Jet Black, Blush, Amethyst, Forest, Ocean, Ember, Christmas), each with a light and dark scheme except Jet Black, which keeps all surfaces pure black in every appearance mode. They only recolor the chrome through the same Material 3 roles; layout, shapes and Google Sans typography don't change per theme. The default is Material You, using dynamic colors on Android 12 and later and the GM3 baseline on older versions. Schemes for the named themes are generated from one accent and one background in `ui/theme/AppThemes.kt`. Christmas is the one theme that adds something: a `#FF5154` red with a pine-green tertiary, and light snowfall over the app (`ui/theme/Snowfall.kt`).

## Principles

1. **Events are the color.** The interface is neutral white, grey and blue. Saturated color belongs only to events, calendars and importance, so color always means something.
2. **Spend boldness in one place.** The month banners are the one decorative element. Don't add gradients, shadows, illustrations or motion anywhere else just for decoration.
3. **Follow the platform.** Use stock Material 3 components and default behaviors before building custom ones. Dynamic color is on by default.
4. **Every mark carries information.** Dots, pills, check circles, fading and strikethrough each encode a state (importance, task, completed, past). Don't use them as decoration.
5. **Act in place.** Common actions happen where you are: tick a task in the list, tap an empty hour to create, hold and drag across hours to create an event that long, hold an event and drag it to move it, snooze from the notification. Full screens are for full editing.
6. **Plain words.** Sentence case, active verbs, no jargon. See [Writing](#writing).

## Color

### Scheme

Material You dynamic color is on by default on Android 12 and later. When it's off or unavailable, the app uses Google's GM3 baseline (`ui/theme/Theme.kt`).

| Role | Light | Dark |
|---|---|---|
| primary | `#0B57D0` | `#A8C7FA` |
| onPrimary | `#FFFFFF` | `#062E6F` |
| primaryContainer | `#D3E3FD` | `#0842A0` |
| secondaryContainer (selected nav pill) | `#C2E7FF` | `#004A77` |
| surface / background | `#FFFFFF` | `#131314` |
| surfaceContainerLow (drawer) | `#F8FAFD` | `#1B1B1B` |
| surfaceContainer | `#F0F4F9` | `#1E1F20` |
| surfaceContainerHigh (FAB) | `#E9EEF6` | `#282A2C` |
| onSurface (ink) | `#1F1F1F` | `#E3E3E3` |
| onSurfaceVariant | `#444746` | `#C4C7C5` |
| outlineVariant (grid lines, dividers) | `#C4C7C5` | `#444746` |
| error | `#B3261E` | `#F2B8B5` |

Always use theme roles in Compose. Never hard-code chrome colors, because dynamic color has to be able to replace them.

### Event palette

Google Calendar's eleven event colors plus ten extended shades (`ui/common/EventColors.kt`): Tomato `#D50000`, Flamingo `#E67C73`, Tangerine `#F4511E`, Banana `#F6BF26`, Sage `#33B679`, Basil `#0B8043`, Peacock `#039BE5`, Blueberry `#3F51B5`, Lavender `#7986CB`, Grape `#8E24AA`, Graphite `#616161`, Raspberry `#880E4F`, Blossom `#FFD6E7`, Cocoa `#5D4037`, Apricot `#FFE0B2`, Lagoon `#006064`, Seafoam `#B2DFDB`, Sapphire `#0D47A1`, Sky `#BBDEFB`, Violet `#4527A0`, Lilac `#E1BEE7`.

- **Text on a chip:** dark ink `#1F1F1F` when the background's luminance is above 0.55, otherwise white.
- **Past and completed items** blend 55% toward the surface color. Their text becomes ink at 75% opacity when the faded background's luminance is above 0.3, otherwise white at 75%.
- **Open tasks never fade,** even when overdue. Something you still owe shouldn't recede.
- **Default color:** an event without its own color takes its importance color, then its calendar's color. The editor calls this "Importance color" or "Calendar color".

### Importance

Importance is the one place where color carries an urgency meaning, so these three colors are reserved for it.

| Level | Color | Meaning |
|---|---|---|
| Low | Google green `#34A853` | Nice to know |
| Medium | Google yellow `#FBBC04` | Normal |
| High | Google red `#EA4335` | Don't miss this |

No importance is a valid state: an item with none shows no mark. An event with importance and no color of its own is filled with its importance color. Never use these three colors for anything else (for example as an error color or a decoration), and never show importance by color alone. It always comes with a label or a dedicated shape.

Within each day, lists show High first, then Medium, Low and items with no importance. Within a level, all-day items come first, followed by timed items in start order. Schedule always shows the current-time line on today, placed after the last started or all-day item.

Grid blocks stay at their scheduled times. When events start together, the more important one takes the left column. In month and all-day rows, the more important item gets the higher available row on its start date.

## Typography

**Google Sans Flex** (bundled, SIL OFL) is the only typeface. The weight and optical-size axes do all the work, so there is no second family and no monospace.

| Style | Size / line | Weight | Used for |
|---|---|---|---|
| headlineSmall | 24 / 32 | Regular | Event page title, editor title field, quick-add input, banner month (Medium) |
| titleLarge | 22 / 28 | Regular | Top app bar, drawer wordmark |
| titleMedium | 16 / 24 | Medium | Section emphasis |
| titleSmall | 14 / 20 | Medium | Card titles, drawer section labels |
| bodyLarge | 16 / 24 | Regular | Editor rows, detail rows, settings |
| bodyMedium | 14 / 20 | Regular | Secondary lines |
| bodySmall | 12 / 16 | Regular | Card time and location |
| labelLarge | 14 / 20 | Medium | Buttons, drawer items |
| labelSmall | 11 / 16 | Medium | Weekday headers, hour labels |

Chips in dense grids use fixed sizes: 13sp for grid blocks (11sp when compact), 12sp for all-day bars, and 10–11sp in the month grid.

Rules:
- Sentence case everywhere: "Thu", not "THU". No all-caps labels and no tracked-out eyebrows.
- Don't accent a single word with weight or color.
- Titles are Regular weight. Medium is for labels and emphasis.

## Shape

| Token | Radius | Used for |
|---|---|---|
| extraSmall | 4dp | All-day bars, month chips |
| small | 8dp | Hour-grid event blocks (6dp when compact) |
| medium | 12dp | Schedule and search cards |
| large | 16dp | FAB, settings groups |
| extraLarge | 28dp | Dialogs, sheets |
| — | 24dp | Month banners |
| full (pill) | 50% | Drawer selection, chips, importance pills, buttons, create menu options |

Radius follows hierarchy: the denser and smaller the element, the tighter the corner. Don't apply one radius to everything.

## Layout and spacing

- **Grid:** 4dp base. Common gaps are 4, 8, 12, 16, 20 and 24dp.
- **Content indent:** detail and editor rows use a 20dp margin, a 42dp icon column, then content at 62dp from the edge. Titles and fields without icons align to that 62dp line.
- **Minimum touch target:** 48dp. Rows are at least 48–52dp tall.
- **Left-aligned** text throughout, except for numbers and labels inside grid cells.

### Calendar views

| View | Key measurements |
|---|---|
| Hour grid (Day, 3 days, Week) | 56dp per hour, 52dp hour gutter, 22dp all-day lanes. Lanes collapse to 2 plus "+N" when there are more than 3 |
| Month | 3-letter weekday headers (today highlighted), 6-week grid of 8dp-radius `surfaceContainerLow` day cells with 2dp gaps (faint border on Jet Black), 34×21dp primary pill for today, 18dp clipped chips with 2dp gaps. When a cell overflows, its last row becomes "+N" |
| Schedule | 52dp date column, 112dp month banners, 6dp gaps between cards |
| Mini month | 40dp rows, 32dp date circles, 4dp event dots |
| Tasks | 56dp rows, 20dp margin, check circle in a 48dp target |

- **Overlapping events** sit side by side in columns, and widen into free columns to their right.
- **Multi-day and all-day items** span across days as bars.
- **Today** gets a filled primary circle behind the date. A selected date uses primaryContainer.
- **Now line:** 2dp primary line with a 10dp dot, on today only, drawn on top of event blocks.
- **Compact mode:** grid columns narrower than 64dp switch to smaller text and show only the start time.
- **Moving events:** hold a timed event to pick it up. Short events also catch a hold in a 48dp band around them. A faint copy stays where it was, and the held event follows your finger in 15-minute steps, across days on the same page, with its new time in a primary pill above it. The grid scrolls when you hold it near the top or bottom. Letting go less than 15 minutes from where it was changes nothing. A repeating event asks "Move recurring event" with the usual three choices, and every move shows "Event moved" or "Task moved" with Undo.

## Components

### Event chips (`ui/common/EventBlocks.kt`)

Chips are solid fills in the event's color with contrasting text, like Google's.

| Component | Where | Contents |
|---|---|---|
| `GridEventBlock` | Hour grid | Title (up to 4 lines when there's room), time when the block is at least 40dp tall (56dp compact) |
| `EventBar` | All-day lanes, month grid | One clipped line |
| `EventCard` | Schedule, search | Title, time, location on its own line, importance pill on the right. In Schedule, open High-importance tasks use a compact single-line slice (`CompactTaskSlice`) and other open tasks collapse into one `"N pending tasks"` slice (`PendingTasksSlice`) that opens Tasks |

Tasks add a **check circle** in front of the title: an outline when open, filled when done. Done tasks are struck through and faded. Importance shows as a **9dp dot ringed in the chip's text color** after the title on blocks and bars (so it stays visible on a same-colored chip and isn't mistaken for a check circle), and as a **labeled pill** on cards and the event page.

A grid block with room for only one line centers it with no vertical padding, so short tasks aren't cut off at the bottom. Text in grid blocks, all-day bars and month chips grows with the system font size until a line no longer fits the chip's height, and stops there.

### Tasks view (`ui/main/TasksView.kt`)

A list of every task in the visible calendars, opened from the drawer like the other views. It ignores the drawer's Tasks checkbox, which only hides tasks from the calendar views.

- A scrollable top tab strip switches between "All", "My Tasks", any custom task lists, and "+ New list". Custom lists can be renamed or deleted (moving their tasks back to "My Tasks") from the list card's overflow menu.
- Tasks sit inside a 16dp-radius `surfaceContainerLow` card, with a separate collapsible "Completed (N)" card below. Sections in titleSmall: "Overdue" in error, then "Today", "Tomorrow" and dates ("Thu, Dec 18") in primary. Each row has a check circle in the task's color that ticks it in place, the title in bodyLarge, and a bodyMedium line with the date (overdue and completed only), time and repeat rule.
- A repeating task shows its next open occurrence, plus its latest missed one from the last 30 days.
- "Completed (N)" folds away completed tasks that were due 30 days ago or later. Ticking a task shows "Task completed" with Undo.
- Ticking saves at once, but the row stays put for 650 ms with its check filled and the strike-through drawn across the title, then moves. Each tick restarts the wait, so several quick ticks move together. With system animations off, rows move at once.
- The Today header shows "2 of 5 done" once one of today's tasks is done. When none are left, "All done for today" with a primary check takes their place.
- Ticking plays the system's confirm haptic, and reopening its toggle-off haptic, so they follow the phone's touch feedback setting. Schedule cards do the same.
- The top bar says "Tasks" with no month picker or today button, and the create button opens quick add on Task.

### Month banners (`ui/main/MonthBanner.kt`)

The signature element. Each month header in Schedule view is a 112dp, 24dp-radius card with a flat seasonal landscape drawn in code, seeded by month so it's stable but varies:

| Season | Months | Scene |
|---|---|---|
| Winter | Dec–Feb | Pale sky, snow hills, pines, snowflakes |
| Spring | Mar–May | Mint sky, green hills, sun, flowers |
| Summer | Jun–Aug | Warm sky, haloed sun, sea with waves, sand |
| Autumn | Sep–Nov | Peach sky, rust hills, a red tree, falling leaves |

The month name sits top-left in headlineSmall Medium ink. Decoration never overlaps it: leaves and similar elements stay to its right. The art is flat shapes only, with no gradients, and is identical in light and dark themes. Don't put banners anywhere except Schedule view, on the phone and the watch.

### Create button

A 56dp FAB with a 16dp radius on surfaceContainerHigh, carrying Google's four-color plus (red `#EA4335`, blue `#4285F4`, green `#34A853`, yellow `#FBBC04`). Tapping it opens **Event** and **Task** as pill-shaped extended FABs in primaryContainer above it, with a 32% scrim behind them. While open, the FAB turns primary and shows ×.

The FAB sits bottom right. Settings → General → Left-handed moves it to bottom left.

### Quick add (`ui/event/QuickAddSheet.kt`)

A modal bottom sheet with one large headlineSmall input ("What, and when?" / "What needs doing, and by when?"):
- **Event / Task chips** at the top right. The wording picks one ("by Friday" means a task) until you tap a chip.
- **A live preview** below the input: the title, when, repeat, and which calendar it will go into and why. With no input, scrollable example chips appear instead. If the input can't be understood, a muted row says what's missing.
- **Importance chip** at the end of the calendar row. Tap it for a menu, or swipe it sideways to move one level through None, Low, Medium and High like the editor's carousel. Each swipe moves exactly one level, however far it goes. Swiping toward the start raises the level.
- **Actions:** "More options" (text button) on the left, "Save" (filled) on the right. The keyboard's Done key also saves.
- **Left-handed** swaps the sides: the chips and Save move to the left, and More options moves to the right.

### Navigation drawer

surfaceContainerLow background. A primary calendar glyph with a "Calendar" wordmark, then:
1. Views (Schedule, Day, 3 days, Week, Month, Tasks), with a pill-shaped secondaryContainer indicator on the selected one.
2. A divider, then "Calendars": checkboxes tinted with each calendar's color, plus "Tasks". Long-pressing a calendar opens its edit dialog in Manage calendars, and closing the dialog goes back to the main screen.
3. "Manage calendars".
4. A divider, then "Settings".

There's no create button in the drawer; creating starts from the FAB.

### Top app bar

Menu button, then the period title ("October", "Sep – Oct", "Oct 2027") with a drop-down arrow that opens the mini month. Search, the today button (a rounded square showing today's date), and the Tasks icon sit on the right.

### Editor

Full screen, with × on the left and a filled pill "Save" on the right. The title field is borderless headlineSmall ("Add title"). Rows are icon plus content, grouped by dividers:

1. Event / Task chips
2. All-day toggle, start, end (hidden for tasks), repeat
3. Importance carousel: None, Low, Medium, High in a row you swipe through, or tap a neighbor. The option in the middle is the one picked and fills with its color. A one-line hint below says how it will notify
4. Location (events only)
5. Notifications
6. Calendar and color
7. Description

Pickers use M3 dialogs. Choices that close as soon as you pick are radio dialogs.

### Event page

A colored square, the title in headlineSmall (with an inline tappable "(API)" suffix for API-created events), then when it happens, the repeat rule, importance (a flag icon in its color and the level), Clock alarms when high importance, location (taps open maps), notifications, calendar and description. Tasks show "Task" or "Task, completed" and a tonal "Mark completed" / "Mark uncompleted" button.

### Settings

Laid out like Android's own Settings. The first screen lists the pages General, Appearance and Sync, each with its icon in a 40dp primaryContainer circle, its name and a one-line summary, then the version. Sync only exists in the Cloud build. Tapping a page slides it in with its name in the top bar. Pages hold grouped surfaces with a 16dp radius on surfaceContainerLow, with primary titleSmall section labels.

### Home screen widget (`widget/`)

A RemoteViews agenda that matches the app without Compose:
- 24dp-radius panel: `#F1F3F4` in light, `#303030` in dark. It follows the app's theme setting, not the launcher's.
- A month title and a "+" shortcut in the header.
- 42dp date badges, filled primary for today.
- 12dp-radius cards tinted with the event's color, with contrasting text and an 18dp importance icon. High-importance tasks each appear as a compact single-line slice with the open check circle (and inline due time if timed), while other pending tasks for the day collapse into a single compact "N pending tasks" slice that opens the Tasks view. When today has no open items, today's row still appears at the top with "Nothing planned for today".

### Watch (`wear/`)

Wear OS Material 3 components in lmnaide's style, always dark on pure black.

- The watch uses the theme picked on the phone, with the same dark accents and surface tints (`ui/theme/NamedThemes.kt`). Material You uses the watch's own dynamic colors. Christmas snows here too.
- Schedule starts each month with a 70dp, 22dp-radius version of the month banner. It drops the year in the current year, and the name shrinks before it reaches the art.
- Today's header is a 24dp filled primary date circle beside "Today".
- Cards have a 16dp radius and are at least 48dp tall. High-importance tasks and the "N pending tasks" slice share one layout, so the check circles and the icon line up.
- A card filled with its importance color shows a flag instead of the importance dot, which would look like a second check circle.
- A ticked task stays put for 650 ms in both Schedule and Tasks, so its burst and fade show before the row leaves.

## Motion

Motion only answers a person's action, and each animation shows where something went or what changed:
- Drawer and sheet slides, and the mini month expanding under the title (with the arrow rotating 180°).
- Pager swipes between periods. A jump of one or two periods swipes there. A longer jump, such as tapping the date button to go back to today, cuts to two periods short and swipes the rest, so you see which way it went. The title waits and changes once, when the jump lands. Schedule does the same with rows: it cuts to a few rows short of the date and scrolls the rest, up when going back in time and down when going forward. The date button squeezes and springs back when tapped.
- The month name in the top bar rolls up when moving forward in time and down when going back. The mini month's days slide in from the side of the arrow you tapped.
- Switching views zooms. A view that shows less time (Month to Day) zooms in, a view that shows more zooms out, and Schedule fades through without zooming.
- Event details and the editor rise from the bottom like full-screen dialogs and sink back when closed. Search, Settings and Manage calendars slide in from the right.
- Ticking a task pops its check circle, with a thin ring and six small sparks in its color that fade within 400 ms, and fades the card to its done color. An event that ends while on screen fades the same way.
- A tapped empty hour pops in, glides to the next hour you tap, and fades when used or dismissed.
- Rows that depend on another field unfold and fold away: the end time when switching between event and task, "Ends on" when a repeat is set, the time when toggling all-day, the people row in quick add, and the all-day lanes when expanded.
- Search results slide into their new places as the query changes.
- Quick-add preview states crossfade.

Transitions between two full layouts (views, screens, months) fade through: the old one is gone in 90 ms before the new one fades in, so two grids of text never overlap. Durations and easing come from `ui/common/Motion.kt` and stay at 400 ms or less. Compose follows the system animation scale, so turning animations off in developer or accessibility settings turns these off too.

There are no entrance animations, no scroll-triggered effects and no looping motion, except the Christmas theme's snowfall, which only shows when someone picks that theme and holds still when system animations are off.

## Notifications

Importance controls how reminders behave, not just how they look. Each level has its own Android notification channel so you can adjust them in system settings.

| Level | Channel | Behavior |
|---|---|---|
| Low | `importance_low` (IMPORTANCE_LOW) | Silent and no pop-up. Waits in the shade |
| Medium, or none | `importance_medium` (IMPORTANCE_HIGH) | Sound and pop-up. "Snooze 10 min" button |
| High | `importance_high` (IMPORTANCE_HIGH) | Strong vibration (600ms ×3), red accent, title prefixed "High importance:". An extra alert at the start or due time, then repeats every 5 minutes up to 3 times |

High-importance repeats stop on "Got it", Snooze, opening the notification, or "Mark done". Swiping the notification away doesn't stop them, deliberately. Task notifications always offer "Mark done".

Copy follows the same voice: "Today, 9 PM – 10 PM", "Due now", "Starting now", "Still not done, was due at 8:50 PM".

## Writing

- **Name things by what people do:** "New event", "Mark completed", "Manage calendars". Avoid system nouns.
- **A button says exactly what happens,** and the same action keeps the same name across the flow: "Delete" leads to "Delete event?".
- **Empty states point to an action or explain:** "Nothing planned today", "Search by title, location, or description", "No events match “dentist”".
- **Errors say what's wrong in the interface's voice,** without apologizing: "The event ends before it starts".
- **Separate metadata with commas or line breaks.** Don't join it with middle dots. Time and location go on separate lines.
- **Use "(No title)"** for untitled items, never an empty string.
- **Use real ranges with an en dash:** "9:30 AM – 9:45 AM". In 12-hour time, drop ":00" ("3 PM").

## Accessibility

- Text on chips is picked for contrast against the actual (possibly faded) background.
- Importance is never shown by color alone. It always has a label, a dot shape, or a named icon.
- Icons that do something have content descriptions ("Open menu", "New event", "Remove notification"). Decorative icons have none.
- Touch targets are at least 48dp. Tiny month chips aren't targets themselves: tapping a month cell opens that day.
- Dark theme is a first-class design, not an inversion: it uses GM3 dark roles and a `#131314` surface.

## Don't

- Don't add gradients, glows, drop shadows on cards, or decorative illustrations outside the month banners.
- Don't use all-caps labels, tracked-out eyebrows, or monospace data labels.
- Don't join metadata with "·", or append "→" to buttons and links.
- Don't use the importance colors for anything but importance.
- Don't use tinted or translucent event blocks with accent stripes (the T3-era style). Chips are solid.
- Don't put a second create button anywhere other than the FAB, the empty-slot "+ New event" in the hour grid, and the widget's "+".

## Known deviations

- The quick-add preview and its confirmation snackbar still join parts with "·" ("Tomorrow · 3 – 5 PM", "Event added · …"), in `QuickAddSheet.kt` `whenLabel` and `save`. These should become commas to match [Writing](#writing).
- The widget hard-codes its RGB colors because RemoteViews can't read the Compose theme. Keep them in sync with the GM3 table above by hand.
