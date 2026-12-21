# Working on Workflow God apps (guide for AI agents and app designers)

An app is a folder of plain YAML files. You change an app by editing those files, then running
the checker. You never need to touch Java, SQL or React to add a field, a task or a rule.

## Where things live

```
apps/<app>/
  app.yaml               name, the workflow a case starts with, who can start, who is admin
  groups.yaml            the teams people belong to
  fields/*.yaml          every question, defined once: label, type, rules
  question-sets/*.yaml   named bundles of fields to reuse across tasks
  tasks/*.yaml           one file per task: who does it, its form, its buttons, attachments
  workflows/*.yaml       the order tasks run in, and conditions that skip them
  tests/*.yaml           saved walk-throughs the checker replays
  sample-users.yaml      people for trying it locally and for the tests (loaded as test people)
schemas/                 JSON Schemas for every file kind (editors can use them for autocomplete)
backend/core             the engine, form rules and checker (plain Java, no database)
backend/server           the web server and database
client                   the screens (React); they draw whatever the server says
```

For the code around workflows (server packages, screens, where to add things, tests), see
[docs/STRUCTURE.md](docs/STRUCTURE.md).

## The rules of the format

- A field is defined once in `fields/` and referenced by key everywhere else. Types: `text`,
  `long_text`, `number`, `money`, `date`, `choice` (with `options`), `multi_choice` (with
  `options`, answer is a list), `yes_no`, `file` (answer is a list of uploaded files) and `table`.
  Rules: `required`, `min`, `max`, `min_length`, `max_length`, `pattern`, `min_rows`, `max_rows`
  (tables), `max_files` (files). `example` shows a hint in the empty box. Retire a field with
  `retired: true` instead of deleting it, so old cases keep their answers.
- A `table` field is an editable grid: `columns:` lists other field keys, one per column. Its
  `result_columns:` are filled in later by the sub-case started for each row (see `for_each`) and are
  read only on the form.
- A task's `form` is a list of sections. A section has a `section` title and can have a
  `description` (shown under the title), `columns: 2` (two-column layout; long text, several-choice
  and table questions take the full width), `include` a question set, list `fields`, be
  `read_only`, be `visible_to` some groups, or `visible_when` a condition.
- A field inside a section can be just its key, or `{field, required, required_when,
  visible_when, read_only, visible_to}`.
- Conditions are short expressions over field keys:
  `budget_amount > 500000`, `department = "Finance" and not security_signoff`,
  `summary != empty`. Operators: `= != > >= < <=`, `and`, `or`, `not`, `contains`, brackets.
  For lists (several choices, files, table rows): `services contains "Hosting"`, `line_items > 3`
  compares the number of rows, and a list on its own is true when it isn't empty.
- Buttons: `submit` (always), `return` (with `to:` a list of earlier steps and `comment:
  required|optional`), `reject` (with `reason: required|optional`).
- A workflow step is `{task, after, when}`. `after` is one step or a list; a step opens once all
  of them are done or skipped. If `when` is false the step is skipped.
- Sub-cases: a step can be `{subflow: <workflow key>, after, when}` instead of a task. It starts a
  sub-case that runs that workflow (from another file in `workflows/`) and the main case waits for
  it. Add `for_each: <table field>` to start one sub-case per row; the row's answers are the
  sub-case's starting answers and its `result_columns` are copied back into the row when it
  finishes. Add `on_child_reject: reject_case` to reject the main case when a sub-case is rejected.
  Reopening the main case before such a step cancels its sub-cases and starts them again.
- `assigned_to`: `group:Name` (a team queue), `group:Name_{field}` (the team is picked from an
  answer, for example `group:Procurement_{region}`; the answer is cleaned to letters, digits and
  `_`), or `starter` (the person who started the case). `fallback: group:Name` is used when the
  picked team doesn't exist. `due_in: 8h` (or `30m`, `2d`, `1w`) sets when the task is due;
  overdue tasks get one reminder. `escalate: {after: 1d, to: group:Leads}` (or `to: starter`) tells
  that team once when the task is still open that long after its due time; it needs `due_in`.
- `working_hours` in `app.yaml` (`time_zone`, `days`, `from`, `to`, `holidays`) makes `due_in`
  count working time: `8h` is eight working hours, `2d` two working days, `1w` a working week.
  Without it, due times are calendar time.
- Groups are written `group:Name` in `assigned_to`, and plain `Name` in lists.
- Admin rights come from the person's role (People screen), not from groups. `admins:` in
  `app.yaml` lists groups whose members can see every case of that app.
- Task `number`s are the numbers people use when they talk about tasks ("task 37").

## How to make a change

1. Edit the YAML files. Prefer adding over renaming; use `retired: true` over deleting.
2. Run `./wg check apps/<app>`. It must print `OK` and every test must pass. Fix what it says;
   its messages name the file and the exact problem.
3. Add or update a file in `tests/` that walks through the new behaviour (see the existing ones;
   each step is `start`, `submit`, `return`, `reject`, `reopen`, `edit`, `claim`, `release` or
   `expect`, and an action can carry `expect_error` to prove a rule blocks it). Add
   `in: <workflow>#<n>` to act inside the n-th sub-case of that workflow. `expect` can check
   `children: {workflow: count}` and `assigned: {task: Team}`.
4. Copy the app folder before your change and run `./wg diff <before> apps/<app>`. Put its plain
   sentences in your summary for the person approving the change. It says whether the change
   is small (safe for cases already running), needs care, or is big (new cases only).
5. To see a form as someone sees it: `./wg preview apps/<app> <task> --as <person>`.
6. For bigger apps run `./wg simulate apps/<app> --cases 200`: it fills in forms with made-up
   answers, runs that many cases to the end (sub-cases too) and lists any task that never ran.

### Running cases and new versions

Publishing (or restarting with changed files) saves a new version. New cases start on it; running
cases stay on their own version until an admin moves them, from the case page (**Move to vN**) or
from the designer's **Running cases on older versions** panel. Whether a case can move follows the
same kinds `./wg diff` prints: small changes move every case; a big change moves none; a change that
needs care moves a case only if it (and its sub-cases) hasn't reached a task the change touches.
A case and its sub-cases always move together, and the move is written in the case history.

Add `--json` to any command for output a program can read. Exit codes: 0 fine, 1 problems, 2 bad command.

## Code changes

If you change the engine or server: `cd backend && mvn test` (core tests always run; the server
test runs when `WG_TEST_DB_URL` points at a Postgres or Docker is available). For the client:
`cd client && npm test && npm run build`. [docs/STRUCTURE.md](docs/STRUCTURE.md) says where each
part lives.

Shared pieces to reuse rather than rebuild in the screens:

- `askFirst()` / `tell()` (`confirm.tsx`) for are-you-sure questions and notices, never the browser's
  `confirm` or `alert`.
- `Scrim` (`ui.tsx`) around any pop-up box or side sheet: focus, Tab, Escape and backdrop clicks.
- `whileLive()` (`ui.tsx`) for searches typed as you go, so an old answer can't replace a newer one.
- `useTitle()` (`ui.tsx`) to name the browser tab; `formatMoney()` (`money.ts`) for amounts.
- New web addresses need nothing extra for safety: `EndpointAccessTest` calls every one signed out and
  as a worker. On the server, `Like.anywhere()` turns a search box into a SQL pattern.
