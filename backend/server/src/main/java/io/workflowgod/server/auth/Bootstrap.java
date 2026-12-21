package io.workflowgod.server.auth;

import io.workflowgod.core.engine.User;
import io.workflowgod.server.WgProperties;
import io.workflowgod.server.app.AppRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;

/**
 * Makes sure someone can sign in after the first start:
 * <ul>
 *   <li>if there is no active admin, an admin with the id {@code admin} is made (password from
 *       {@code admin-password}, to be changed at first sign-in);</li>
 *   <li>with {@code seed-sample-users} on (the {@code dev} profile), every app's sample-users.yaml people are added as test
 *       users with {@code sample-password}, so the saved walk-throughs can be tried by hand.
 *       People already in the directory keep their details; sample people gain any missing groups.</li>
 *   <li>with it off, a warning names how many sample people are still active from an earlier
 *       dev start, since they share a known password.</li>
 * </ul>
 */
@Component
public class Bootstrap {

    private static final Logger log = LoggerFactory.getLogger(Bootstrap.class);

    public Bootstrap(Directory directory, AppRegistry apps, WgProperties props, TransactionTemplate tx) {
        tx.executeWithoutResult(t -> run(directory, apps, props));
    }

    private void run(Directory directory, AppRegistry apps, WgProperties props) {
        if (!directory.anyActiveAdmin()) {
            String pw = props.adminPassword() == null || props.adminPassword().isBlank() ? "Admin-Change-Me-1" : props.adminPassword();
            if (directory.find("admin").isPresent()) {
                directory.update("admin", "Administrator", null, Directory.Role.admin, Set.of());
                directory.setActive("admin", true);
                directory.setPassword("admin", Passwords.hash(pw), true);
            } else {
                directory.insert("admin", "Administrator", null, Directory.Role.admin, false, Passwords.hash(pw), true, Set.of());
            }
            directory.log(null, "admin.bootstrapped", "admin", null);
            log.warn("No admin existed, so one was made: sign in as 'admin' with the admin-password setting and choose a new password");
        }
        if (!props.seed()) {
            long leftOver = apps.slots().stream().flatMap(slot -> slot.sampleUsers().keySet().stream()).distinct()
                    .map(directory::find).flatMap(Optional::stream).filter(p -> p.test() && p.active()).count();
            if (leftOver > 0) {
                log.warn("{} sample people from sample-users.yaml are still active and share the sample password."
                        + " Remove them with People > Remove test people unless this is a test setup", leftOver);
            }
            return;
        }
        String hash = null;
        int added = 0;
        for (AppRegistry.Slot slot : apps.slots()) {
            for (User u : slot.sampleUsers().values()) {
                Set<String> groups = new LinkedHashSet<>(u.groups());
                groups.retainAll(slot.current().groups().keySet());
                boolean admin = u.inAny(slot.current().app().admins());
                Directory.Person existing = directory.find(u.id()).orElse(null);
                if (existing == null) {
                    if (hash == null) {
                        hash = Passwords.hash(props.samplePasswordOrDefault());
                    }
                    directory.insert(u.id(), u.name(), null, admin ? Directory.Role.admin : Directory.Role.worker, true, hash, false, groups);
                    added++;
                } else if (existing.test() && !existing.groups().containsAll(groups)) {
                    Set<String> merged = new LinkedHashSet<>(existing.groups());
                    merged.addAll(groups);
                    directory.setGroups(u.id(), merged);
                }
            }
        }
        if (added > 0) {
            log.info("Added {} sample people from the apps' sample-users.yaml as test users (password: the sample-password setting)", added);
        }
    }
}
