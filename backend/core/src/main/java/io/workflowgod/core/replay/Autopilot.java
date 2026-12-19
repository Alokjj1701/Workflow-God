package io.workflowgod.core.replay;

import io.workflowgod.core.engine.CaseState;
import io.workflowgod.core.engine.Engine;
import io.workflowgod.core.engine.TaskRun;
import io.workflowgod.core.engine.User;
import io.workflowgod.core.form.ResolvedForm;
import io.workflowgod.core.model.TaskDef;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Works cases through an app the way people would: for every open task it picks someone who may
 * work it, fills the form with believable answers that pass its rules, and submits. Used by
 * {@code wg simulate} and by tests that walk a whole flow, sub-workflows included.
 *
 * <p>Answers come from, in order: {@code overrides} (to steer a case down a path), the field's
 * {@code example}, then a value made up from the field's type and rules.
 */
public final class Autopilot {

    private final MemoryCases cases;
    private final Map<String, User> people;
    private final Map<String, Object> overrides;
    private final Random random;
    private final List<String> worked = new ArrayList<>();

    public Autopilot(MemoryCases cases, Map<String, User> people, Map<String, Object> overrides, long seed) {
        this.cases = cases;
        this.people = people;
        this.overrides = overrides;
        this.random = new Random(seed);
    }

    /** Task keys submitted so far, in order. */
    public List<String> worked() {
        return worked;
    }

    /**
     * Submits open tasks until nothing is left or {@code maxSubmits} is reached.
     * Returns a sentence about anything that got stuck, or null when every case finished.
     */
    public String run(int maxSubmits) {
        Engine engine = cases.engine();
        int n = 0;
        while (n < maxSubmits) {
            List<MemoryCases.Open> open = cases.openRuns();
            if (open.isEmpty()) {
                return null;
            }
            MemoryCases.Open next = open.get(0);
            CaseState s = next.state();
            TaskRun run = next.run();
            User who = people.values().stream().filter(u -> engine.canWork(u, run)).findFirst().orElse(null);
            if (who == null) {
                return "Nobody in the sample people can work " + engine.app().task(run.taskKey).title() + " (waiting for "
                        + (run.assignedGroup != null ? run.assignedGroup : run.assignedUser) + ")";
            }
            Map<String, Object> answers = fill(engine, s, run, who);
            cases.act(s, out -> engine.submit(s, run.id, answers, who, out));
            worked.add(run.taskKey);
            n++;
        }
        return "Stopped after " + maxSubmits + " submissions";
    }

    /** Answers for every editable field, worked out twice so fields that appear after the first answers get filled too. */
    public Map<String, Object> fill(Engine engine, CaseState s, TaskRun run, User who) {
        Map<String, Object> answers = new LinkedHashMap<>();
        for (int pass = 0; pass < 3; pass++) {
            ResolvedForm form = engine.form(s, run, who, answers);
            for (ResolvedForm.Field f : form.allFields()) {
                if (f.editable() && !answers.containsKey(f.key())) {
                    answers.put(f.key(), value(f));
                }
            }
        }
        return answers;
    }

    private Object value(ResolvedForm.Field f) {
        return sample(f, overrides, random);
    }

    /** A believable answer for one field that passes its rules (see the class comment for where it comes from). */
    public static Object sample(ResolvedForm.Field f, Map<String, Object> overrides, Random random) {
        if (overrides.containsKey(f.key())) {
            return overrides.get(f.key());
        }
        if (f.example() != null) {
            return f.example();
        }
        ResolvedForm.Limits l = f.limits();
        return switch (f.type()) {
            case "number", "money" -> {
                BigDecimal lo = l != null && l.min() != null ? l.min() : null;
                BigDecimal hi = l != null && l.max() != null ? l.max() : null;
                BigDecimal v;
                if (lo != null && hi != null) {
                    v = lo.add(BigDecimal.valueOf(random.nextInt(hi.subtract(lo).intValue() + 1)));
                } else if ("money".equals(f.type())) {
                    long[] sizes = {50_000, 800_000, 3_000_000, 7_000_000, 15_000_000, 60_000_000, 300_000_000};
                    v = BigDecimal.valueOf(sizes[random.nextInt(sizes.length)]);
                } else {
                    v = BigDecimal.valueOf(1 + random.nextInt(50));
                }
                if (lo != null && v.compareTo(lo) < 0) {
                    v = lo;
                }
                if (hi != null && v.compareTo(hi) > 0) {
                    v = hi;
                }
                yield v;
            }
            case "date" -> LocalDate.of(2027, 1, 15).plusDays(random.nextInt(60)).toString();
            case "choice" -> f.options().get(random.nextInt(f.options().size()));
            case "multi_choice" -> List.of(f.options().get(0));
            case "yes_no" -> random.nextBoolean();
            case "file" -> List.of(Map.of("id", "sim-" + random.nextInt(1_000_000), "name", "document.pdf"));
            case "table" -> {
                List<Map<String, Object>> rows = new ArrayList<>();
                int count = l != null && l.minRows() != null ? Math.max(1, l.minRows()) : 2;
                for (int i = 0; i < count; i++) {
                    Map<String, Object> row = new HashMap<>();
                    for (ResolvedForm.Field c : f.columns()) {
                        if (c.editable()) {
                            row.put(c.key(), sample(c, overrides, random));
                        }
                    }
                    rows.add(row);
                }
                yield rows;
            }
            case "long_text" -> text("Notes for " + f.label().toLowerCase() + ". Everything checked against the documents on file and found in order.", l);
            default -> text("Sample " + f.label().toLowerCase(), l);
        };
    }

    private static String text(String s, ResolvedForm.Limits l) {
        if (l != null && l.minLength() != null) {
            while (s.length() < l.minLength()) {
                s = s + " " + s;
            }
        }
        if (l != null && l.maxLength() != null && s.length() > l.maxLength()) {
            s = s.substring(0, l.maxLength());
        }
        return s;
    }

    /** For messages: the task title of a key. */
    public static String title(Engine engine, String taskKey) {
        TaskDef t = engine.app().task(taskKey);
        return t == null ? taskKey : t.title();
    }
}
