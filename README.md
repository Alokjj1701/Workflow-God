# Workflow-God
Build workflow form simple to complex - Shit has a lot of AURA NO CAPPPP

An open-source way to build business workflows (like Appian) where the whole app is a handful of
simple text files. Change a task, add a question or a rule by editing a file, run one check, done.

## What's in the box

A sample **Proposal review** app that runs start to finish:

1. A requester fills in the proposal (with a file attached).
2. Technical review and, for budgets over 5 lakh, legal review happen side by side.
3. Final approval. Any reviewer can approve, send it back with a comment, or reject it.
4. An admin can reopen the case from any task, keeping or clearing earlier answers, or fix an
   answer without reopening anything.
5. Everything is recorded in a history that shows only what each person is allowed to see, and
   can't be quietly changed.

## Run it

You need Java 21, Maven, Node 20+ and Docker.

```bash
# 1. Start the database
docker compose up -d

# 2. Start the server (port 8080)
cd backend && mvn -q install -DskipTests && cd server && mvn spring-boot:run

# 3. In a second terminal, start the screens (port 5173)
cd client && npm install && npm run dev
```

Open http://localhost:5173. Use the "Working as" menu at the top to switch between the sample
people: Asha (requester), Priya (reviewer), Lena (legal), Vikram (approver), Meera (admin).

After you change the app's files, restart the server. New cases use the new design; cases
already running keep the design they started with.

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
```

It checks every file, every reference and every condition, then replays the saved walk-throughs
in `apps/proposal-review/tests`. Other commands: `./wg diff` (what changed, in plain words, and
whether running cases can take it), `./wg preview` (a form as one person sees it).

See [AGENTS.md](AGENTS.md) for the file format and how to make changes (written so any AI agent
can follow it).

## Tests

```bash
cd backend && mvn test
```

The server test needs a database: it uses Docker if available, or set
`WG_TEST_DB_URL=jdbc:postgresql://localhost:5432/workflowgod` to use the one from step 1.

## Licence

MIT, see [LICENSE](LICENSE).
