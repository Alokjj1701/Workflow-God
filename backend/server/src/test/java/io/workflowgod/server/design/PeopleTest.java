package io.workflowgod.server.design;

import io.workflowgod.core.engine.User;
import io.workflowgod.server.design.DesignService.ChangeView;
import io.workflowgod.server.design.DesignService.ProblemView;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PeopleTest {

    static final Set<String> GROUPS = Set.of("Requesters", "Legal", "Admins");
    static final List<String> ADMINS = List.of("Admins");
    static final User MEERA = new User("meera", "Meera Iyer", Set.of("Admins"));

    private static boolean hasError(List<ProblemView> ps, String text) {
        return ps.stream().anyMatch(p -> p.severity().equals("ERROR") && p.message().contains(text));
    }

    @Test
    void readsAGoodFile() {
        People.Parsed p = People.parse("""
                # comment
                asha:  { name: Asha Rao, groups: [Requesters] }
                meera: { name: Meera Iyer, groups: [Admins, Legal] }
                """, GROUPS);
        assertTrue(p.ok(), p.problems().toString());
        assertEquals(Set.of("Admins", "Legal"), p.people().get("meera").groups());
    }

    @Test
    void refusesUnknownGroupsBadIdsAndMissingNames() {
        People.Parsed p = People.parse("""
                asha: { name: Asha Rao, groups: [Finance] }
                Bad Id: { name: X, groups: [Legal] }
                lena: { groups: [Legal] }
                """, GROUPS);
        assertFalse(p.ok());
        assertTrue(hasError(p.problems(), "no group 'Finance'"));
        assertTrue(hasError(p.problems(), "id should be"));
        assertTrue(hasError(p.problems(), "lena needs a name"));
    }

    @Test
    void refusesBrokenYaml() {
        assertFalse(People.parse("asha: { name: [", GROUPS).ok());
        assertFalse(People.parse("- just a list", GROUPS).ok());
        assertFalse(People.parse("", GROUPS).ok());
    }

    @Test
    void keepsAtLeastOneAdmin() {
        Map<String, User> nobody = Map.of("asha", new User("asha", "Asha", Set.of("Requesters")));
        assertTrue(hasError(People.safety(nobody, ADMINS, null), "Nobody would be an admin"));
    }

    @Test
    void anAdminCantRemoveThemselves() {
        Map<String, User> people = Map.of(
                "meera", new User("meera", "Meera Iyer", Set.of("Legal")),
                "vikram", new User("vikram", "Vikram", Set.of("Admins")));
        assertTrue(hasError(People.safety(people, ADMINS, MEERA), "your own admin rights"));
        assertTrue(hasError(People.safety(Map.of("vikram", people.get("vikram")), ADMINS, MEERA), "your own admin rights"));
        assertTrue(People.safety(people, ADMINS, people.get("vikram")).isEmpty());
    }

    @Test
    void describesChangesInWords() {
        Map<String, User> before = Map.of(
                "priya", new User("priya", "Priya Shah", Set.of("Requesters")),
                "lena", new User("lena", "Lena Gomes", Set.of("Legal")));
        Map<String, User> after = Map.of(
                "priya", new User("priya", "Priya S.", Set.of("Requesters", "Legal")),
                "omar", new User("omar", "Omar Khan", Set.of("Admins")));
        List<String> s = People.diff(before, after, ADMINS, ADMINS).stream().map(ChangeView::sentence).toList();
        assertTrue(s.contains("Priya Shah is renamed to Priya S."), s.toString());
        assertTrue(s.stream().anyMatch(x -> x.startsWith("Priya S. joins Legal")), s.toString());
        assertTrue(s.contains("New person Omar Khan (omar), in Admins."), s.toString());
        assertTrue(s.stream().anyMatch(x -> x.startsWith("Lena Gomes (lena) is removed")), s.toString());
    }
}
