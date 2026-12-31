# Data and workflow

The shared understanding for every repo and every Claude session. Read this before building or storing anything.

## The point

Jono's data and workflow must never become opaque to him. He must be able to keep using them, and keep changing them, without Claude and even without Google.

## The four roles

| | Role | Holds |
|---|---|---|
| **Claude** | Orchestrator, assistant, planner, builder | Nothing. Artifacts use sample data only |
| **Google Drive** (Docs, Sheets) | Long-term data storage | All raw data |
| **Project apps** | Deterministic viewers and transformers of data, used day to day | Only internal and temporary app state |
| **Obsidian** | The long-term, diary-style backbone of his personal life data | Human-readable notes only |

Git holds code, generic templates and tests with invented data. Google Calendar is a display.

## Drive and Obsidian: both, not either

Drive holds the working data. Obsidian stays in the loop: whatever he does in an app also shows up in his local markdown files, soon after and without him asking. An app is a nice way to look at his data, never the only way.

| He does this in an app | Drive gets | Obsidian gets |
|---|---|---|
| Marks a movie watched, adds one to a list, rates it or adds a note | The full record | The same movie on his seen or to-watch list, with the date, rating and note |
| Starts, finishes or wants a book | The full record | The same, on his book lists |
| Logs time with someone | The log entry | A line that links to that person's note |
| Cooks or saves a recipe, plans a trip, logs his day | The full record | A readable list of it |

- **It flows both ways.** What he does in an app reaches his notes, and what he writes in his notes reaches the apps: a movie added or ticked in Obsidian shows up in Jono Dash.
- **Apps write in the notes he already keeps**, in a section of their own under a heading with `#ai-gen`, such as `# From Jono Dash #ai-gen`. Everything outside that section is his and is never changed.
- **Only what he changed counts.** When reading his notes, compare them with last time. Never undo something because a line is missing or old, and never read the app's own lines back as his.
- **His own writing starts and stays in Obsidian.** Real notes about people never go in the hub sheet.
- **Drive is readable too.** The hub's `log` tab is for syncing; its script fills plain tabs from it.
- **There is a copy outside Google.** A scheduled script on the laptop saves the sheets as CSV files, outside the vault.

These are the targets. What isn't built yet is listed in the plan, under "Data gaps".

## Before shipping anything that stores data

1. **Where is the raw data?** In Drive. A phone or browser copy is a cache, plus changes waiting to sync.
2. **Can he read it there without the app?** Named tabs and columns, plain text, one row per thing. No compressed or encoded text, and no JSON as the only copy.
3. **What reaches Obsidian, and when?** If it's about his life, it goes there as readable lists, written by an app and not by Claude. A feature that saves such data isn't finished until this works.
4. **Does it work with Claude gone?** No step may need a Claude session, a scheduled Claude task or a claude.ai page.
5. **Could someone else pick it up?** The README says how to build it, run it, and where its data is.

If an answer is no, say so to Jono before building, and write the gap in the plan.

## Obsidian

- Claude never writes prose there. The prose is Jono's.
- Generated content is lists meant for him to read, tagged `#ai-gen`.
- No JSON, logs, ids, hashes, sync files or raw data.
- In a note he has written, an app may only add and update its own `#ai-gen` section. Keep a copy first, and check that the rest is unchanged.
- For movies, `core/MovieNotes.kt` and `MovieSync.kt` in `now-widget` do this. Build on them for books and the rest.

## Git

- Nothing personal in files, tests, screenshots, commit messages or history.
- Before pushing to a public repo or its Pages site, check the diff for personal information.
- Merge finished work to main, unless the branch is a real alternative idea.
- Never commit signing keys, hub keys or tokens. Builds may use the existing signing key without saving a copy.

## Working together

- Phone first. Work offline and sync later.
- Sensitive records with their own private sheet stay there. Link to them; don't merge them.
- Cloud chats handle repos, Google data and app builds. Claude on the Linux laptop handles anything that must touch that machine.
- The build plan is `docs/workflow-plan.md` in the private `jonomf/backplan` repo. If it disagrees with this file, this file wins; tell Jono.
