# How Workflow God is put together

A one-page map for anyone building on it. Workflows themselves are plain YAML (see
[AGENTS.md](../AGENTS.md)); this page is about the code around them.

## Top level

| Folder | What's in it |
|---|---|
| `apps/` | The workflows this server runs, one folder each (YAML). |
| `schemas/` | JSON Schemas for every YAML file kind, for editor autocomplete and checks. |
| `backend/core/` | The engine: loading and checking workflows, running cases, form rules, walk-throughs, the `wg` command. Plain Java, no database. |
| `backend/server/` | The web server: sign-in, people, cases in Postgres, notifications, the designer's API. |
| `client/` | The screens (React + Vite). They draw what the server sends; forms and tables come from each workflow's own definition. |
| `e2e/` | Optional click-through tests in a real browser (Playwright). Not part of the normal test run. |
| `docs/` | Longer guides, such as company sign-in ([SSO.md](SSO.md)) and this map. |
| `test-data/`, `scripts/` | The 500 test people and the script that loads them. |
| `tools/` | The bridge that lets Claude Desktop or Claude Code edit designs. |
| `wg` | Runs the `wg` command: `./wg check apps/<app>`, `./wg simulate apps/<app>`. |

## Server packages (`backend/server/src/main/java/io/workflowgod/server/`)

| Package | Holds |
|---|---|
| `api` | Every web address the screens and scripts call, one controller per area, and `ApiErrors` (every error comes back as a plain `{ message, fieldErrors }`). |
| `auth` | Sign-in, sessions, people and teams (`Directory`), passwords, access tokens, company sign-in, the admin history log, security headers. `AuthFilter` is the door every request passes. |
| `cases` | Starting and working cases (`CaseService`), storing them (`CaseRepository`), comments, and the shapes sent to the screens (`Views`). |
| `app` | The workflows loaded from `apps/` and their versions (`AppRegistry`), plus each workflow's category, owner, pause and retirement (`AppSettings`, `Workflows`). |
| `design` | The designer: drafts, checking, publishing, previews, new workflows and the ready-made starters (`AppTemplates`, files in `resources/starters/`). |
| `notify` | In-app notices, email, webhooks, due-time and escalation watchers, out-of-office hand-over. |
| `records` | Case export and the optional clean-up of old finished cases. |
| `web` | Serves the built screens from the server itself when `WG_CLIENT_DIR` is set (`Screens`), with caching and the page security policy; keeps the NUL character out of everything stored (`PlainText`). |
| `reports`, `prefs`, `setup`, `files`, `assistant` | Reports; saved views; the set-up checklist, workspace name and welcome; upload rules and limits; design by chat with Claude. |

Database changes are Flyway migrations in `backend/server/src/main/resources/db/migration`
(`V<n>__what.sql`, never edited once released). Settings are in `application.yml`, each with a `WG_...`
environment variable.

## Screens (`client/src/`)

| File or folder | Holds |
|---|---|
| `App.tsx` | Sign-in state, the top bar and the routes; admin screens and the designer load only when opened (`#/`, `#/cases/<id>`, `#/runs/<id>`, `#/admin/...`, `#/design`). |
| `api.ts` | Every call to the server and the shapes it returns. |
| `Home.tsx`, `TaskPage.tsx`, `CasePage.tsx` | My work, a task's form (answers kept on the server as people type), a case. |
| `FieldInput.tsx` | Draws any question by its type, and tables (`TableField`, `ReadTable`). |
| `grid.tsx`, `gridLogic.ts` | Table paging, finding, sorting, totals and CSV. The logic file has no screen code and is tested. |
| `time.ts` | Times in words ("in 2d", "3h ago"), tested. |
| `money.ts` | Money in the workspace's currency, tested. |
| `confirm.tsx` | `askFirst()` and `tell()`: the app's own are-you-sure box. Use these, not the browser's `confirm` or `alert`. |
| `admin/` | Workflows, People, Open work, Reports, History, Connections, Set-up. |
| `designer/` | The designer: flow, step panel, questions, settings, build guide, preview, review and publish, the chat. |
| `ui.tsx`, `styles.css`, `theme.ts` | Shared pieces (including `Scrim` for any pop-up box or side sheet, `useTitle`, `whileLive`), the look, light and dark. |

## Adding things

- **A screen:** a component in `client/src/` (or `admin/`), a route in `App.tsx`, calls in `api.ts`.
  Follow an existing page: the hero (eyebrow, title, one plain sentence), then cards; plain words,
  an empty state that says what to do, errors shown with `Callout`.
- **A web address:** a method on the controller for that area in `api/`. Admin-only addresses go
  under `/api/admin/` (the filter locks them) and check `admin(me)` too. `EndpointAccessTest` calls
  every address signed out and as a worker, so a new one is covered automatically.
- **A table:** a migration `V<next>__name.sql`, and a small repository class next to the code that uses it.
- **A ready-made workflow:** a folder under `backend/server/src/main/resources/starters/` with sample
  people and walk-throughs, listed in `AppTemplates.STARTERS`. `AppTemplatesTest` checks and runs it.

## Tests

| Command | Covers |
|---|---|
| `cd backend && mvn test` | Engine, checker and every server flow (needs Postgres: `WG_TEST_DB_URL`). |
| `cd client && npm test` | Table and time logic, no browser. |
| `cd client && npm run build` | Type-checks every screen. |
| `cd e2e && npm test` | Optional browser click-throughs against a running dev server. |
| `./wg check apps/<app>` | One workflow's files and walk-throughs. |
