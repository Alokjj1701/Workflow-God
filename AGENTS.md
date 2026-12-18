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
  sample-users.yaml      people for trying it locally (no passwords yet)
schemas/                 JSON Schemas for every file kind (editors can use them for autocomplete)
backend/core             the engine, form rules and checker (plain Java, no database)
backend/server           the web server and database
client                   the screens (React); they draw whatever the server says
```

## The rules of the format

- A field is defined once in `fields/` and referenced by key everywhere else. Types: `text`,
  `long_text`, `number`, `money`, `date`, `choice` (with `options`), `yes_no`. Rules: `required`,
  `min`, `max`, `min_length`, `max_length`, `pattern`. Retire a field with `retired: true`
  instead of deleting it, so old cases keep their answers.
- A task's `form` is a list of sections. A section can `include` a question set, list `fields`,
  be `read_only`, be `visible_to` some groups, or `visible_when` a condition.
- A field inside a section can be just its key, or `{field, required, required_when,
  visible_when, read_only, visible_to}`.
- Conditions are short expressions over field keys:
  `budget_amount > 500000`, `department = "Finance" and not security_signoff`,
  `summary != empty`. Operators: `= != > >= < <=`, `and`, `or`, `not`, brackets.
- Buttons: `submit` (always), `return` (with `to:` a list of earlier steps and `comment:
  required|optional`), `reject` (with `reason: required|optional`).
- A workflow step is `{task, after, when}`. `after` is one step or a list; a step opens once all
  of them are done or skipped. If `when` is false the step is skipped.
- Groups are written `group:Name` in `assigned_to`, and plain `Name` in lists.
- Task `number`s are the numbers people use when they talk about tasks ("task 37").

## How to make a change

1. Edit the YAML files. Prefer adding over renaming; use `retired: true` over deleting.
2. Run `./wg check apps/<app>`. It must print `OK` and every test must pass. Fix what it says;
   its messages name the file and the exact problem.
3. Add or update a file in `tests/` that walks through the new behaviour (see the existing ones;
   each step is `start`, `submit`, `return`, `reject`, `reopen`, `edit` or `expect`, and an
   action can carry `expect_error` to prove a rule blocks it).
4. Copy the app folder before your change and run `./wg diff <before> apps/<app>`. Put its plain
   sentences in your summary for the person approving the change. It says whether the change
   is small (safe for cases already running), needs care, or is big (new cases only).
5. To see a form as someone sees it: `./wg preview apps/<app> <task> --as <person>`.

Add `--json` to any command for output a program can read. Exit codes: 0 fine, 1 problems, 2 bad command.

## Code changes

If you change the engine or server: `cd backend && mvn test` (core tests always run; the server
test runs when `WG_TEST_DB_URL` points at a Postgres or Docker is available). For the client:
`cd client && npm run build`.
