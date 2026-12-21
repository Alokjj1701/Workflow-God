# Workflow-God
Build workflow form simple to complex - Shit has a lot of AURA NO CAPPPP

An open-source way to build business workflows (like Appian) where the whole app is a handful of
simple text files. Change a task, add a question or a rule by editing a file, run one check, done.

## What's in the box

Three sample apps that run start to finish:

- **Proposal review**, small: a requester fills in a proposal, technical and legal reviews run side by
  side, then a final approval.
- **Vendor onboarding**, 50 tasks: a request with an editable grid of line items, region-based queues,
  screening, a security assessment and a bank-detail check that run as **sub-cases**, one review
  sub-case per line item, approvals by spend, then setup in the finance system.
- **Loan origination**, 50 tasks: application, credit, fraud investigation (sub-case), one valuation
  sub-case per collateral item and one check per guarantor, approvals by amount, documents and
  disbursement (sub-case).

What every app gets:

- **Sign-in and two roles.** Admins add people, put them in teams, build and change workflows and
  reopen cases. Workers only work on tasks.
- **Team queues and claiming.** A task goes to a team (or to the person who started the case). Anyone
  in the team can take it, give it back, or an admin can hand it to one person.
- **Long forms.** Sections with descriptions and two-column layout, paragraph questions, several-choice
  questions, file questions, and editable grids (tables) whose rows can each start a sub-case.
- **Notifications.** An in-app inbox (the bell), and email when a task arrives, is sent back, is
  reopened or goes past its due time. Email is logged to the console until you set an SMTP server.
- **Reports.** Admins see, per app, running cases, how long cases usually take, cases started and
  finished each week, and which tasks and teams have work waiting or overdue.
- **New workflows from the screens.** Designer → **New workflow**: start from scratch (a working
  request-then-approval flow to build on), from a ready-made workflow for a common job (purchase
  request, time off, access request; kept in `backend/server/src/main/resources/starters/`), or from a
  copy of a workflow you already run, give it a name,
  and it opens in the designer. It's checked before it goes live; History records who made it.
- **A welcome on first sign-in.** A four-card tour in plain words: for people doing tasks, where their
  work is, how team queues and tasks work, and out of office; for admins, the set-up checklist,
  building workflows and keeping work moving. It shows once; the account menu brings it back.
- **First-time set-up.** Admins get a seven-step checklist on their home screen (and in the account
  menu): name the workspace, add their own name and email, add people, put them in teams, make the first workflow, try a case, and
  tell people how to sign in (with a ready-to-copy message). Each step ticks itself off from what's in
  the workspace. The workspace name shows on the sign-in page and at the top of every screen.
- **Build guide in the designer.** Above the designer, six plain steps every workflow needs (say what
  it's for, set up teams, lay out the steps, ask the questions, check and preview, publish), ticked
  off from the draft itself. Each one says why it matters and jumps to where it's done; it folds away
  once you know your way around. Empty lists explain what goes in them.
- **Preview a form before publishing.** From a step (**Preview**) or from Review & publish (**Preview
  the forms**), see each step's form from the unpublished draft exactly as its team will, type into it
  to get a feel, and step through the workflow. Nothing is saved.
- **Tables that grow.** Every table of answers (editable or read-only, on tasks and on the case page)
  comes from the columns the workflow defines, so new, renamed or retyped columns need no screen changes.
  Big tables get pages of 25, a find box and sorting by any column (without changing the saved order),
  totals for number and money columns, CSV download of read-only tables, undo for a removed row, and the
  row with a problem is highlighted and brought into view. Cases keep their own version's form.
- **Workflows.** Admins see every workflow in one list, grouped by category: version and when it was
  last published, who owns it, running cases, open and overdue tasks, and who has unpublished changes.
  Search it, open one in the designer, **pause new cases** while you fix something, or **retire** one
  nobody should start any more (hidden from lists, nothing deleted, can be brought back); running cases
  carry on either way. **Download** saves a workflow as one file; **New workflow → Bring in from a file**
  makes it on another server (test to live, say), checked first and recorded in History. Category, owner and pause are kept outside the design, so changing them publishes nothing;
  categories also group the start tiles on everyone's home screen.
- **Open work.** Admins see every open task in running cases, filter by app, team, overdue or not yet
  taken, tick up to 200 at once, and give them to one person or put them back in their team's queue.
  Tasks that closed meanwhile are skipped with a reason; each move is in the case history and in History.
- **Comments and @mentions.** Anyone who can see a case can comment on it, about the whole case or one
  task. Writing `@login` tells that person in the app and by email; people who can't see the case aren't
  told, and the writer is shown who they were. Comments can't be edited or deleted, so they stay part of
  the record.
- **Saved views.** On My work, anyone can search their tasks, show only overdue ones, and save the
  filters under a name to come back to with one click; admins can do the same on Open work. Each person
  keeps up to 20 views per screen, and only sees their own.
- **Records.** Admins download any case as one file with everything about it (answers, tasks, history,
  comments), and cases as a CSV spreadsheet from Reports. Cells that look like spreadsheet formulas are
  kept as text. Finished cases can be removed after a set number of days (`WG_RETENTION_FINISHED_CASE_DAYS`,
  off by default); a case goes only when it and all its sub-cases are finished and none is **on hold** (admins
  put a case on hold from its page, with a reason, for an audit or legal matter). Exports, holds and removals are
  in History.
- **Keyboard and screen readers.** A skip link past the top bar, focus moves to each new page, every box
  on a task form is tied to its label, help text and error (grid cells say their column and row), required
  questions and wrong answers are announced, and icon-only buttons say what they do.
- **Escalation.** A task can say who to tell when it stays overdue (`escalate: {after: 2d, to: group:Leads}`).
  They get a notice once, the case history records it, and webhooks can pass it on. In the vendor sample,
  an unconfirmed budget goes to the onboarding admins two days after it was due.
- **Working hours.** An app can say when people work (time zone, days, hours, holidays; designer → Settings); due times then
  count working time, so a task due in 8 hours opened on Friday evening is due Monday afternoon.
- **Out of office.** Anyone can set the days they're away and who covers (account menu → Out of office).
  Admins can set it for someone else from People → Away.
  When it starts, the tasks they have move to that person, and new tasks for them go straight there.
- Reopen any task keeping or clearing answers, fix an answer without reopening, and a history that
  shows only what each person may see and can't be quietly changed.

## Run it

You need Java 21, Maven, Node 22+ and Docker.

```bash
# 1. Start the database
docker compose up -d

# 2. Start the server (port 8080). It runs every app in apps/.
#    The dev profile also loads each app's sample people so you can try every role.
cd backend && mvn -q install -DskipTests && cd server && mvn spring-boot:run -Dspring-boot.run.profiles=dev

# 3. In a second terminal, start the screens (port 5173)
cd client && npm install && npm run dev
```

Open http://localhost:5173 and sign in.

- **First admin:** user `admin`, password `Admin-Change-Me-1`. You must choose a new password the
  first time. Set `WG_ADMIN_PASSWORD` to start with a different one.
- **Sample people** from each app's `sample-users.yaml` (for example `asha`, `priya`, `meera` in
  Proposal review) are loaded as test people with the password `Workflow-God-1`, so you can try each
  role. This only happens with the `dev` profile, because they all share one known password. Without
  it, a server starts with just the admin; if sample people are left over from a dev start, the server
  log says so and **People → Remove test people** takes them out.

### 500 test users

```bash
scripts/load-test-users.sh            # asks the running server to load test-data/test-users.csv
```

It signs in as an admin (`ADMIN_USER`, default `admin`; it asks for the password, or reads
`ADMIN_PASSWORD`; `WG_URL` if the server isn't on localhost:8080) and loads 500 people spread over every team of both 50-task apps, all marked as test data with
the password `Test-User-2027` (`TEST_PASSWORD` to change it). Running it again changes nothing.
Remove them any time from **People → Remove test people**. `test-data/make-test-users.py` makes the file.

### Running it for your team

For a real server, build both halves once and let the server serve the screens too, so people open
one address and there is no second web server to run:

```bash
cd client && npm ci && npm run build && cd ..
cd backend && mvn -q install -DskipTests && cd ..
WG_CLIENT_DIR=$PWD/client/dist WG_CLIENT_URL=https://workflows.example.com WG_SECURE_COOKIES=true \
  java -jar backend/server/target/workflow-god-server-0.1.0-SNAPSHOT.jar
```

Put it behind your usual HTTPS proxy or load balancer. Built files are cached by browsers for a year
(their names change with each build) and the page itself is checked every time, so copying a new
`client/dist` into place reaches people on their next visit, with no restart.

### Settings

| Setting | What it does |
| --- | --- |
| `WG_APPS_DIR` | Folder of apps to run (default `apps`). `WG_APP_DIR` runs a single app instead. |
| `WG_CLIENT_DIR` | The built screens (`client/dist`). When set, the server serves them at its own address. |
| `WG_CLIENT_URL` | The address people open, used for links in emails (default `http://localhost:5173`). The server warns at start-up if email is on and this still points at localhost. |
| `WG_SMTP_HOST`, `WG_SMTP_PORT`, `WG_SMTP_USERNAME`, `WG_SMTP_PASSWORD`, `WG_MAIL_FROM` | Send real email. Without a host, emails are written to the server log. |
| `WG_EMAIL_GROUP_TASKS` | Email the whole team when a task lands in its queue (default on). |
| `WG_SECURE_COOKIES` | Set to `true` behind HTTPS so the sign-in cookie is only sent over HTTPS. |
| `WG_SESSION_HOURS` | How long a sign-in lasts without use (default 12). |
| `WG_SSO_HEADER`, `WG_SSO_TRUSTED_PROXIES` | Company sign-in through a sign-in proxy; see [docs/SSO.md](docs/SSO.md). |
| `WG_OIDC_ISSUER`, `WG_OIDC_CLIENT_ID`, `WG_OIDC_CLIENT_SECRET`, `WG_OIDC_REDIRECT_URI` | Company sign-in straight with Entra ID, Okta, Google or Keycloak (OpenID Connect); see [docs/SSO.md](docs/SSO.md). |
| `WG_TIME_ZONE` | The organisation's time zone, for example `Asia/Kolkata` (default: the server's). |
| `WG_UPLOAD_TYPES`, `WG_UPLOAD_MAX_MB` | Which file types people may upload (default: PDF, pictures, office files, text, CSV, email, zip) and the largest size (default 25 MB). |
| `WG_RETENTION_FINISHED_CASE_DAYS` | Remove finished cases (with sub-cases, history, comments and files) this many days after they finish. 0 keeps everything (default). |
| `WG_WEBHOOKS_ALLOW_PRIVATE`, `WG_WEBHOOKS_ALLOW_HTTP` | Let webhooks point inside your own network, or at plain http:// addresses (both off by default). |
| `WG_LOGIN_FAILURES_PER_ADDRESS` | Wrong passwords from one address in 10 minutes before sign-in from it pauses (default 20). |

Security notes: passwords are stored as PBKDF2 hashes and must be at least 10 characters, mix letters
with numbers or symbols, and not be a common password or the person's own name or id. Sign-ins are
random tokens stored hashed; they end after `WG_SESSION_HOURS` without use and after 30 days at most.
Ten wrong passwords lock an account for 15 minutes, and 20 wrong passwords from one network address in
10 minutes pause sign-in from it, counted across all servers (`WG_LOGIN_FAILURES_PER_ADDRESS`; behind a proxy also set
`server.forward-headers-strategy: framework`). Every page and API call checks the person's role and
teams, and admin addresses are locked a second time before they reach their handler; a test calls
every address signed out and as a worker to prove it. Browser changes need the screens' own header and,
when the browser names where the request came from, it must be this server or `WG_CLIENT_URL`. Anyone
can **sign out everywhere** from the account menu; switching a person off or changing their role signs
them out too. Answers carry strict browser headers (no framing, no type guessing, no scripts in API answers or
downloads, HTTPS-only when `WG_SECURE_COOKIES=true`), and there are no cross-site (CORS) permissions.
Admins see a **History** screen of who added or changed people, published designs, moved or reopened
cases and changed passwords or keys; like case histories, each line is chained so changes show.
Uploads must be an allowed type and really be what their name says (a program renamed to `.pdf` is
refused); names are cleaned, and files always download as attachments with a type the server chose.

**Other systems** (an ERP, a script, a reporting tool) call the same `/api` addresses with an access
token an admin makes on the **Connections** screen: `Authorization: Bearer wgt_…`. A token acts as one person
(make a person just for the system, such as `erp-bot`), only for what it was given: `read` (look),
`start` (start cases), `work` (take, fill in and submit tasks, comment) and `admin` (admin addresses,
only for an admin's token). Tokens never sign in, change passwords, make tokens or change designs; they
end within a year, can be revoked at once, and only a hash is stored. Making and revoking are in History.
**Webhooks** (same screen, **Connections**) tell another system when a case starts, finishes, is rejected
or reopened, or a task opens, is submitted, sent back or given to someone. Messages carry the case (number and
title, which can include an answer if the app's case title uses one) and the task, never the form's answers; are signed (`X-WG-Signature: sha256=` HMAC of `X-WG-Timestamp` + `.` + body with
the webhook's secret), are written in the same transaction as the change and retried for about four
hours. By default only https:// addresses outside your own network are allowed.

Email, Teams or Slack can be added as another notification channel without touching
the workflow engine (see `backend/server/src/main/java/io/workflowgod/server/notify`).

After you change an app's files, restart the server or publish from the designer. New cases use the
new design. Cases already running keep the design they started with until an admin moves them: the
designer lists running cases on older versions, says which can move safely, and moves them in one click.

## Change the design by chatting with Claude

Admins can describe a change in plain words and let Claude make it in their draft. Claude never
publishes: you review the change in the designer and click **Review & publish** yourself.

- **In the app:** open **Design → Ask Claude** and paste your own Claude API key (from the Claude
  Console). It is stored encrypted (set `WG_SECRET_KEY`, or one is made in `data/secret.key`).
- **From Claude Desktop or Claude Code, no API key:** in the Ask Claude panel click the link icon
  (**Use Claude Desktop or Claude Code**), make a personal token, and copy the ready-made config.
  Claude Desktop runs `tools/claude-desktop-bridge.mjs` (Node 18+); Claude Code connects straight
  to `http://localhost:8080/mcp`. Revoke a token there any time.

## Check an app after changing it

```bash
./wg check apps/proposal-review
./wg simulate apps/vendor-onboarding --cases 200   # run 200 made-up cases through the whole app
```

It checks every file, every reference and every condition, then replays the saved walk-throughs
in `apps/proposal-review/tests`. Other commands: `./wg diff` (what changed, in plain words, and
whether running cases can take it), `./wg preview` (a form as one person sees it).

See [docs/STRUCTURE.md](docs/STRUCTURE.md) for a map of the code, and [AGENTS.md](AGENTS.md) for the file format and how to make changes (written so any AI agent
can follow it).

## Tests

```bash
cd backend && mvn test
```

The server test needs a database: it uses Docker if available, or set
`WG_TEST_DB_URL=jdbc:postgresql://localhost:5432/workflowgod` to use the one from step 1.

The screens' table logic (sorting, finding, totals, CSV) has its own quick tests, with no browser:

```bash
cd client && npm test
```

Click-through tests in a real browser live in `e2e/` and are optional: start Workflow God with the
dev profile, then `cd e2e && npm run setup` once and `npm test`. See `e2e/README.md`.

## Licence

MIT, see [LICENSE](LICENSE).
