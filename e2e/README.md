# Click-through tests

These open Workflow God in a real browser and click through it the way people do: an admin sets up
the workspace and makes a workflow, and a proposal goes from intake through review to approval.
They are optional and separate from `mvn test` and the client build, so nothing else needs a browser.

## Run them on your computer

1. Start Workflow God with the dev profile, which loads the sample people (see "Run it" in the main
   README): the database, the server on port 8080, and `npm run dev` in `client/` on port 5173.
2. Once, install the test tool and its browser:

   ```bash
   cd e2e && npm run setup
   ```

3. Run the tests:

   ```bash
   npm test
   ```

   `npm run test:headed` shows the browser while it works. When a test fails, `npx playwright
   show-report` opens what happened, with screenshots.

Set `WG_E2E_URL` to test another address, and `WG_E2E_PASSWORD` if your sample people use a
different password. The tests make a new workflow and a new proposal each run, named with a short
code, so they can run again and again on the same database.
