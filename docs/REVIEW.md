# Reviewing pull request 3 (for Friday)

Everything since PR 2 is in this one pull request. Nothing is merged. All 135 server tests and 10
screen tests pass, here and in the GitHub checks. **No screen has been clicked through in a real
browser**: the cloud machine that built this has none. Please try the path below before merging.

## Short version: in order

Three terminals, from the repository folder, on the `claude/project-thread-u1dzaf` branch:

```bash
# 1. database and server
docker compose up -d
cd backend && mvn -q install -DskipTests && cd server && mvn spring-boot:run -Dspring-boot.run.profiles=dev

# 2. screens (second terminal), then open http://localhost:5173
cd client && npm install && npm run dev

# 3. browser click-through tests (third terminal)
cd e2e && npm run setup && npm test
```

Then look at these three screens first, signed in as the sample people (password `Workflow-God-1`):

1. **A task form** (asha, start Proposal review): type half of it, reload, and check the answers
   come back; try a long answer with line breaks.
2. **The case page** for that proposal (after priya and vikram approve): answers in full, the
   history, and Print this case.
3. **People** (meera): edit someone, untick a team or switch them off, and read what it says.

The rest of this guide has the longer click-through, what changed, and what you can drop.

## New since my last update in chat (22 Dec)

- **People who leave or move:** switching someone off asks first, and team tasks they had taken go
  back to the queue (the screen says how many). Taking someone out of a team does the same for that
  team's tasks.
- **Long forms:** answers are kept on the server as people type, also when a send is refused.
- **Case pages:** long answers in full, history folded to the latest 15, a find box over many
  answers, and **Print this case**.
- **Task form:** a **Reload** button when someone else changed the task meanwhile.
- **Small fixes:** search boxes capped at 200 characters, removing your Claude key asks first,
  being signed out says why, tab titles show unread notifications, and the tab has the Workflow God
  icon.
- **Checks:** a speed check with 600 cases (lists answer in under 50 ms), and GitHub checks that run
  every test on each push.

## Start it on your laptop (about 5 minutes)

You need Java 21, Maven, Node 22+ and Docker.

```bash
docker compose up -d                                   # the database
cd backend && mvn -q install -DskipTests && cd server
mvn spring-boot:run -Dspring-boot.run.profiles=dev     # the server, port 8080 (leave running)
# second terminal:
cd client && npm install && npm run dev                # the screens, port 5173
```

Open http://localhost:5173. The dev profile loads sample people who all use the password
`Workflow-God-1`: **meera** (admin), **asha** (starts proposals), **priya** (technical review),
**vikram** (final approval). The built-in admin is `admin` / `Admin-Change-Me-1` (you choose a new
password at first sign-in).

The first start runs new database steps (V6 to V19). On a database you care about, back it up first.

## Run the browser click-through tests (optional, about 5 minutes)

With the server and screens running as above, in a third terminal:

```bash
cd e2e
npm run setup        # once: installs Playwright and its browser
npm test             # or: npm run test:headed  to watch it click
```

Two tests run: an admin sets up the workspace and makes a workflow, and a proposal goes from intake
through review to approval (including a reload to check typed answers come back). They have never
run on a real browser, so a failure may be the test rather than the app: `npx playwright show-report`
shows screenshots of what happened.

## A 15-minute click-through

1. **Sign in as meera.** The welcome tour shows once. Try the **Show** button and Caps Lock note on
   the password box first.
2. **Set-up checklist** (account menu): name the workspace, pick a currency, see steps tick off.
3. **Workflows → New workflow → Time off request.** Name it; the designer opens with the build guide.
   Use **Preview** on a step, then go back to Workflows and try pausing new cases.
4. **People**: open someone, set them out of office, then **Open work** to hand tasks over in bulk.
   Try **Switch off** on a test person who has taken a task: it asks first, and the task goes back
   to their team's queue.
5. **Sign out, sign in as asha** in another browser (or a private window). Start **Proposal review**,
   fill in half the form, **reload the page**: the answers should come back with a note.
   Paste a long paragraph with line breaks, then send it.
6. **Sign in as priya**, open **Team queues**, **Take** the task, press **Approve** with a required
   answer missing (a list of what's missing shows at the top), then fill it in and approve.
7. **Sign in as vikram** and give final approval. Open the case: long answers show in full,
   history shows the latest 15 entries, and **Print this case** gives a plain paper copy.
8. **Back as meera**: **Reports**, **History** (admin actions, chained so changes show) and
   **Connections** (access tokens, webhooks). Try a confirm box (revoke a token you just made).
9. Optional, for the big samples: `scripts/load-test-users.sh` loads 500 test people across the two
   50-task apps (vendor onboarding, loan origination). Remove them later from **People**.

Things to look at closely, because they were built without seeing them: the top bar on a narrow
laptop and a phone, pop-up boxes in light mode, long tables in forms, and printing.

## What changed, in plain words

- **Who does what:** admins build and change workflows and look after people; everyone else just
  works their tasks. Sample people load only for testing.
- **Signing in and security:** stronger passwords, lockouts after wrong guesses, sign out
  everywhere, company sign-in (through a sign-in proxy or straight with Entra ID, Okta, Google or
  Keycloak), access tokens for other systems, webhooks, an admin history log, upload checks, strict
  browser headers. A test calls every address signed out and as a worker.
- **First-time use:** a set-up checklist, a welcome tour, a guided designer with preview, ready-made
  workflows to start from, plain empty screens and errors.
- **Many workflows:** a Workflows screen with categories, owners, pausing and retiring, moving
  running cases to a new version, and moving a workflow between servers as one file.
- **Daily work:** out of office with hand-over, comments with @mentions, saved views, Open work
  with bulk reassign, escalation and due times in working hours, reports, case export, optional
  clean-up of old cases (off unless you set it).
- **Forms and tables:** each case keeps the version it started on; tables page, find, sort, total
  and export; answers are kept on the server as people type; long answers show in full.
- **Polish and fixes (this week):** faster first load, the app's own confirm boxes, keyboard-friendly
  pop-ups, tab titles, currency, printing, and fixes for future due times, stale lists, silent
  failures, odd pasted characters, searches with `_` or `%`, and tasks left with someone who was
  switched off.
- **Running it for a team:** with `WG_CLIENT_DIR=client/dist` the server serves the screens itself,
  so there is one address. The README section "Running it for your team" has the command.
- **For people building on it:** [STRUCTURE.md](STRUCTURE.md) maps the code; AGENTS.md lists the
  shared pieces to reuse.

## Commits you can drop

Each is self-contained; drop the pair together where there are two. Each was checked to come out
cleanly. On the branch, for example:

```bash
git revert --no-edit 8ff0f80                 # vite 6 upgrade (then: cd client && npm install)
git revert --no-edit 2b517f8 b1fa676         # browser tests, both commits
```

| What | Commits | Why it's separate |
| --- | --- | --- |
| vite 6 upgrade | `8ff0f80` | Fixes a development-only npm audit warning; changes the build tool's major version. |
| Higher text contrast | `2ab511c` | Makes quieter text easier to read (WCAG AA); slightly changes the look. |
| Browser click-through tests | `b1fa676`, `2b517f8` | Playwright in its own `e2e/` folder; never run here. |
| GitHub checks | `ea9c0c7`, `75e21b8` | Runs the tests on every push; drop if you'd rather not use Actions. |

## Checked here

- A server with 600 extra cases: My work, case lists, Open work and searches each answered in under
  50 ms; 600 cases started in about 2 seconds.
- A crawl of every address as an admin and as workers, odd input (very long text, hidden characters,
  broken JSON) and two people pressing the same button at once: no server errors.

## Never tried for real

- Any screen in a browser (see above), and the Playwright tests.
- Real email through an SMTP server (emails go to the server log without one).
- Company sign-in against a real Entra ID, Okta or Google (tested against a pretend provider).
- Webhooks to a real receiving system.

## Left out on purpose

- **Two-step sign-in** is parked, as you asked on 21 Dec. The work so far is kept aside, not in
  this pull request.
