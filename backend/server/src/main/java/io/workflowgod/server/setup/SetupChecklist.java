package io.workflowgod.server.setup;

import io.workflowgod.server.auth.Directory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * The first-time set-up checklist for admins. Each step is worked out from what's already in the
 * workspace, so it ticks itself off however the admin did it (screens, CSV import, company sign-in...).
 */
@Service
public class SetupChecklist {

    /** One step: {@code link} is the screen where it's done, {@code detail} says where things stand. */
    public record Step(String key, String title, String why, boolean done, String detail, String link) {
    }

    public record Status(String workspace, String currency, boolean hidden, int done, int total, List<Step> steps) {
    }

    private final Workspace workspace;
    private final JdbcTemplate jdbc;

    public SetupChecklist(Workspace workspace, JdbcTemplate jdbc) {
        this.workspace = workspace;
        this.jdbc = jdbc;
    }

    public Status status(Directory.Person me) {
        String name = workspace.name();
        int people = count("select count(*) from users where active and not is_test and role = 'worker'");
        int inTeams = count("select count(distinct g.user_id) from user_groups g join users u on u.id = g.user_id where u.active and not u.is_test");
        int workflows = count("select count(*) from directory_events where action in ('app.created', 'design.published')");
        int tried = count("select count(*) from cases");
        int signedIn = count("select count(*) from users where active and not is_test and role = 'worker' and last_login_at is not null");

        List<Step> steps = new ArrayList<>();
        steps.add(new Step("name", "Name your workspace", "It's shown on the sign-in page and at the top of every screen, so people know they're in the right place. Pick the currency money fields count in here too.",
                name != null, name != null ? name : null, null));
        boolean hasEmail = me.email() != null && !me.email().isBlank();
        steps.add(new Step("you", "Add your own name and email", "So people know who set this up, and so notices and password resets reach you.",
                hasEmail && !"Administrator".equals(me.name()), hasEmail ? me.email() : null, "#/admin/users/edit/" + me.id()));
        steps.add(new Step("people", "Add the people who'll do the work", "Add them one by one, or load a CSV file with everyone at once.",
                people > 0, people == 0 ? null : people + (people == 1 ? " person so far" : " people so far"), "#/admin/users"));
        steps.add(new Step("teams", "Put people in teams", "Tasks go to a team, and everyone in it sees the task in their team's queue.",
                inTeams > 0, inTeams == 0 ? null : inTeams + (inTeams == 1 ? " person is in a team" : " people are in teams"), "#/admin/users"));
        steps.add(new Step("workflow", "Make your first workflow", "Start from a ready-made approval and change the steps and questions to fit how you work.",
                workflows > 0, null, "#/admin/workflows/new"));
        steps.add(new Step("try", "Try it yourself", "Start a case and work through it, so you see exactly what people will see. If you can't start one, add yourself to a team that can.",
                tried > 0, null, "#/"));
        steps.add(new Step("invite", "Tell people how to sign in", "Send them the address and their temporary password. They choose their own password when they first sign in.",
                signedIn > 0, signedIn == 0 ? null : signedIn + (signedIn == 1 ? " person has signed in" : " people have signed in"), null));
        int done = (int) steps.stream().filter(Step::done).count();
        return new Status(name, workspace.currency(), workspace.setupHidden(), done, steps.size(), steps);
    }

    private int count(String sql) {
        Integer n = jdbc.queryForObject(sql, Integer.class);
        return n == null ? 0 : n;
    }
}
