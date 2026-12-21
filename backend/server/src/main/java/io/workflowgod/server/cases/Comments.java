package io.workflowgod.server.cases;

import io.workflowgod.core.engine.CaseState;
import io.workflowgod.core.engine.EngineException;
import io.workflowgod.core.engine.User;
import io.workflowgod.core.model.TaskDef;
import io.workflowgod.server.app.AppRegistry;
import io.workflowgod.server.auth.Directory;
import io.workflowgod.server.notify.NotificationService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Array;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Comments on a case, for questions and hand-over notes that aren't answers to a form. Anyone who can
 * see the case can read and add comments. Writing {@code @login} tells that person; people who can't
 * see the case aren't told, and the writer hears which names those were.
 */
@Service
public class Comments {

    public static final int MAX_LENGTH = 4000;
    private static final Pattern MENTION = Pattern.compile("(?<![\\w.@])@([A-Za-z0-9][A-Za-z0-9._-]{0,63})");

    private final JdbcTemplate jdbc;
    private final CaseRepository repo;
    private final Directory directory;
    private final NotificationService notices;
    private final AppRegistry apps;

    public Comments(JdbcTemplate jdbc, CaseRepository repo, Directory directory, NotificationService notices, AppRegistry apps) {
        this.jdbc = jdbc;
        this.repo = repo;
        this.directory = directory;
        this.notices = notices;
        this.apps = apps;
    }

    public List<Views.CommentView> list(UUID caseId, User user) {
        checkCanSee(caseId, user);
        CaseState s = repo.find(caseId).map(CaseRepository.Loaded::state).orElse(null);
        return jdbc.query("select id, run_id, author_id, body, mentions, created_at from case_comments where case_id = ? order by id",
                (rs, i) -> view(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), strings(rs.getArray(5)),
                        rs.getTimestamp(6).toInstant(), s), caseId);
    }

    @Transactional
    public Views.CommentPostView add(UUID caseId, String runId, String body, User user) {
        checkCanSee(caseId, user);
        String text = body == null ? "" : body.strip();
        if (text.isEmpty()) {
            throw new EngineException(EngineException.Kind.INVALID, "Write something first", Map.of("body", "Required"));
        }
        if (text.length() > MAX_LENGTH) {
            throw new EngineException(EngineException.Kind.INVALID, "Keep a comment under " + MAX_LENGTH + " characters", Map.of("body", "Too long"));
        }
        CaseState s = repo.find(caseId).map(CaseRepository.Loaded::state)
                .orElseThrow(() -> new EngineException(EngineException.Kind.NOT_FOUND, "There is no such case, or you can't see it"));
        String run = runId == null || runId.isBlank() ? null : runId.strip();
        if (run != null && s.run(run).isEmpty()) {
            throw new EngineException(EngineException.Kind.INVALID, "That task isn't part of this case");
        }

        // Who was mentioned, and of those, who can see the case.
        List<String> told = new ArrayList<>();
        List<Views.PersonRef> cannotSee = new ArrayList<>();
        for (String login : mentionedLogins(text)) {
            Directory.Person p = directory.find(login).filter(Directory.Person::active).orElse(null);
            if (p == null || p.id().equals(user.id())) {
                continue;
            }
            User u = p.asUser();
            if (repo.canSee(caseId, u.id(), u.groups(), u.admin())) {
                told.add(p.id());
            } else {
                cannotSee.add(new Views.PersonRef(p.id(), p.name()));
            }
        }
        Long id = jdbc.queryForObject("insert into case_comments (case_id, run_id, author_id, body, mentions) values (?, ?, ?, ?, ?) returning id",
                Long.class, caseId, run, user.id(), text, told.toArray(String[]::new));
        if (!told.isEmpty()) {
            String excerpt = text.length() > 400 ? text.substring(0, 400) + "…" : text;
            // The notice opens the case, where the comment is, rather than the task form.
            notices.mentioned(told, user.name(), "#" + s.number + " " + s.title, excerpt, caseId, null);
        }
        Views.CommentView v = view(id == null ? 0 : id, run, user.id(), text, told, Instant.now(), s);
        return new Views.CommentPostView(v, cannotSee);
    }

    /** Distinct logins written as {@code @login}, in order, ignoring a trailing full stop. */
    static List<String> mentionedLogins(String text) {
        Set<String> out = new LinkedHashSet<>();
        Matcher m = MENTION.matcher(text);
        while (m.find()) {
            String login = m.group(1).replaceAll("[._-]+$", "");
            if (!login.isEmpty()) {
                out.add(login);
            }
            if (out.size() >= 20) {
                break;
            }
        }
        return List.copyOf(out);
    }

    private Views.CommentView view(long id, String runId, String authorId, String body, List<String> mentions, Instant at, CaseState s) {
        String taskTitle = null;
        if (runId != null && s != null) {
            taskTitle = s.run(runId).map(r -> {
                TaskDef t = apps.engine(s.appKey, s.appVersion).app().task(r.taskKey);
                return t == null ? r.taskKey : t.title();
            }).orElse(null);
        }
        return new Views.CommentView(id, authorId, directory.name(authorId), runId, taskTitle, body,
                mentions.stream().map(m -> new Views.PersonRef(m, directory.name(m))).toList(), at);
    }

    private void checkCanSee(UUID caseId, User user) {
        if (!repo.canSee(caseId, user.id(), user.groups(), user.admin())) {
            throw new EngineException(EngineException.Kind.NOT_FOUND, "There is no such case, or you can't see it");
        }
    }

    private static List<String> strings(Array a) throws SQLException {
        return a == null ? List.of() : List.of((String[]) a.getArray());
    }
}
