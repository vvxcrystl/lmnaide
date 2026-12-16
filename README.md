<img src="assets/icon.svg" width="64" height="64" alt="">

# lmnaide Calendar

lmnaide Calendar is an Android calendar built with Jetpack Compose and Material 3, with Material You colors, Google Sans Flex type, solid event chips and illustrated month banners. It works offline, with optional account sync through a separate Node.js server and a browser calendar. See [server/README.md](server/README.md) for setup, HTTPS deployment, event sharing and cross-device testing.

Both build editions use the original app package, `dev.lmnaide.calendar`. The Cloud build adds optional sync; the Offline build has no accounts or network access. Choose one edition to install. Version `0.0.7-alpha` upgrades the existing main app in place when signed with the same key, preserving its calendars, events and settings.

Created in [T3 Code](https://t3.codes). [DESIGN.md](DESIGN.md) covers the design system, and [AGENTS.md](AGENTS.md) has setup and testing steps for coding agents.

<p>
  <img src="assets/screenshots/schedule.png" width="24%" alt="Schedule view with an October banner and a week of events">
  <img src="assets/screenshots/month-dark.png" width="24%" alt="Month view in dark mode with colored event chips">
  <img src="assets/screenshots/week.png" width="24%" alt="Week view with timed events on a grid">
  <img src="assets/screenshots/quick-add-dark.png" width="24%" alt="Quick add sheet turning 'Weekend trip to Banff Oct 23 to Oct 25' into an all-day event">
</p>

## Features

### Views

The app has five views: Schedule, Day, 3 days, Week and Month. Swipe left or right to change the period. In Day, 3 days and Week, tap an empty hour to add an event there, or press and hold, then drag, to pick the start and end in 15-minute steps. Tap the month name for a date picker, and tap the date button in the top bar to jump back to today.

Overlapping events sit side by side, and multi-day events stretch across the days they cover. Past events are dimmed, and a line marks the current time.

<p>
  <img src="assets/screenshots/day.png" width="24%" alt="Day view with two overlapping work events">
  <img src="assets/screenshots/event-details-dark.png" width="24%" alt="Event details in dark mode showing high importance, a reminder and the Work calendar">
  <img src="assets/screenshots/widget-dark.png" width="24%" alt="Agenda widget on the home screen">
  <img src="assets/screenshots/schedule-dark.png" width="24%" alt="Schedule view in dark mode">
</p>

### Quick add

Tap + and type a sentence such as "Lunch with Sam tomorrow at noon" or "Pay rent by Friday". The parser runs offline and previews the title, day, time and repeat as you type. Press Save or the keyboard's Done key to add it. More options opens the full editor with those fields filled in.

- Sentences with "by" become tasks. You can also pick Event or Task yourself.
- It understands relative and exact dates, 12- and 24-hour times, time ranges that cross midnight, durations, and common repeats like "every Monday".
- Date ranges such as "Oct 23 to Oct 25", "Oct 23-25" or "Fri to Sun" become multi-day events.
- If you give a time but no day, the event goes on the day you're looking at.
- If the wording is unclear, the sheet asks for more detail instead of guessing.
- New events use your default duration and reminders.

Quick add picks a calendar in this order:

1. A keyword match. Set keywords per calendar in Manage calendars, for example "produce, shift" on Work.
2. The calendar you used last time for the same title.
3. A calendar whose name appears in the text.
4. Your default calendar.

Tap the calendar in the preview to change it before saving.

### Add highlighted text

Highlight a date or event sentence in another app, then choose **Add to calendar** from its text-selection menu (it may be under the overflow menu). A prefilled quick-add sheet lets you check the date, edit the title and pick a calendar before saving. A date on its own gets an editable “New event” title. Saving or dismissing returns to the source app without changing its text. This works in apps that support Android's standard text-selection actions.

For apps with their own message-selection menus, you can also share the selected text to **Add to calendar**. In Google Messages, long-press a message, choose **More → Share**, then **lmnaide Calendar — Add to calendar**.

### Events and tasks

Events have a title, a start and end (timed, all-day or multi-day), a location that opens in your maps app, a description, a color and a calendar.

Tasks have a due date with an optional time and can repeat. Check them off from the schedule, the task page or the notification. Each occurrence of a repeating task is checked off separately. You can create a task from the + menu or switch any event to a task. A toggle in the drawer shows or hides tasks.

Events and tasks can repeat daily, every weekday, weekly, monthly or yearly, with an optional end date. When you edit or delete a repeating item, you choose between this one, this and following, or all of them.

### People

Add device contacts to an event from quick add or the editor. In quick add, names after "with" are matched against your contacts. For example, "Movie night with Sam, Dario, Elon and I on the 10th at 7pm" adds Sam, Dario and Elon. You can use a first or last name: both "Sam" and "Altman" match a contact named "Sam Altman". If a name matches more than one contact, the app asks which one you mean. "I" is skipped. Tap a name in the event details to open that contact.

People are stored on the device only. The app never sends invitations.

### Importance and reminders

Mark any event or task as Low (green), Medium (yellow) or High (red). Each level notifies you differently:

| Level  | Notification |
|--------|--------------|
| Low    | Silent. It waits in the notification shade. |
| Medium | Normal sound, with a Snooze button. |
| High   | A reminder 30 minutes before, strong vibration and an extra alert at the start or due time. It repeats every 5 minutes, up to 3 times, until you tap Got it, snooze, open the event or finish the task. |

An event without a color of its own shows in its importance color, or in its calendar's color when it has no importance. Swipe the importance row in the editor to pick a level.

Each calendar can also have a default importance, which new events on that calendar start with. It can also have its own default notifications, such as 1 day and 1 hour before for Work. New events on that calendar start with all of them. Pick a preset or choose Custom… to enter any number of minutes, hours, days or weeks, up to a year. The event editor's Add notification has the same Custom… option. Calendars without their own list use the default notification from Settings.

Each event can have several reminders. They use exact alarms, so they fire on time, and the app reschedules them after a reboot or a time zone change.

High importance events and tasks also get one-time alarms in your Clock app: one 30 minutes before, and one at each of the item's notification times. All-day items count from 9 am. Android's Clock interface accepts a time of day but no date, so lmnaide sends each alarm in the 24 hours before it rings. It sends any alarms due in that window whenever you open the app or save an item. If you haven't opened it, an **Add alarms to Clock** notification lists them, and tapping it adds them. To skip the tap, turn on **Settings → General → Add Clock alarms automatically**. It asks Android to let lmnaide display over other apps, which Android requires before an app can open Clock in the background. lmnaide then adds each alarm on its own, even with the screen off. Clock doesn't follow later edits, so change or delete alarms in Clock. Each recurring occurrence is handled separately, including skipped and completed occurrences.

Check Clock to confirm the alarm: receiving apps can require confirmation, and Android does not report whether they created it. Changing or deleting the event does not update an alarm already sent to Clock; manage that alarm in Clock. The 30-minute in-app reminder works independently, including when Clock is unavailable. Setup prompts and in-app reminders need notification permission.

### Calendars

Create, rename, recolor and delete calendars from Manage calendars. Show or hide each one from the drawer, and long-press one there to edit it. A Holidays calendar comes preloaded with Canadian holidays.

### Search

Search matches event titles, locations and descriptions.

### Home-screen widget

The Calendar agenda widget shows upcoming days with date badges, colored event cards, open tasks by name and importance dots. Tap a card to open the event, or tap + to add one. The widget resizes, scrolls and follows the app's light or dark setting. It updates when events, tasks, calendar visibility or settings change.

To add it, long-press your home screen, open Widgets and pick Calendar agenda.

### Themes and settings

Choose System, Light or Dark, then pick one of nine themes: Material You (colors from your wallpaper, the default), Lemonade, Jet Black, Blush, Amethyst, Forest, Ocean, Ember or Christmas. Jet Black is always dark. Christmas adds light snowfall over the app.

<p>
  <img src="assets/screenshots/themes-settings.png" width="24%" alt="Theme picker in Settings">
  <img src="assets/screenshots/theme-lemonade.png" width="24%" alt="The drawer in the Lemonade theme">
  <img src="assets/screenshots/theme-blush.png" width="24%" alt="The drawer in the Blush theme">
  <img src="assets/screenshots/theme-jet-black.png" width="24%" alt="The drawer in the Jet Black theme">
</p>

Settings is split into pages, like Android's own Settings. General covers the first day of the week, 24-hour time, and the default calendar, event length and reminder. Appearance holds the themes, and Sync (Cloud build only) holds cloud sync and public calendar details.

## Building

You need JDK 17 and the Android SDK with platform 37. Gradle downloads the right JDK on its own, as set in `gradle/gradle-daemon-jvm.properties`.

```sh
./gradlew installCloudRelease    # installs lmnaide Calendar with optional sync
./gradlew installOfflineRelease  # installs lmnaide Calendar without network access
./gradlew assembleCloudRelease   # app/build/outputs/apk/cloud/release/app-cloud-release.apk
./gradlew installCloudDebug      # a debuggable build, for development
```

Use a release build on your phone. Debug builds are debuggable and skip R8, so scrolling and swiping in them drop frames. Release builds are signed with your local debug key, so they install over a debug build without losing data.

The app runs on Android 8.0 (API 26) and later.

## Project layout

```
app/src/main/java/dev/lmnaide/calendar/
├── data/        Room entities, DAOs, repository, settings (SharedPreferences)
├── domain/      Occurrence model, recurrence expansion, event index
├── reminders/   Exact-alarm scheduler and broadcast receiver
└── ui/
    ├── main/        Drawer, top bar, month, time grid and schedule views, mini month
    ├── event/       Event details and editor
    ├── search/      Search
    ├── settings/    Settings
    ├── calendars/   Calendar management
    ├── common/      Shared components, dialogs, formatting
    └── theme/       Material 3 color schemes and typography
```

Timed events are stored as UTC instants. All-day events are stored as plain dates with no time zone, so they stay on the same day when you travel. A repeating event is stored once, and the app expands it into individual occurrences for the dates on screen.

## Third-party assets

Google Sans Flex is bundled under the SIL Open Font License. See `third_party/google-sans-flex/OFL.txt`.
