package io.workflowgod.core.expr;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The small condition language used in visible_when, required_when and a step's when.
 *
 * <pre>
 *   budget_amount &gt; 1000000 and department = "Engineering"
 *   not security_signoff or risk_notes != null
 * </pre>
 *
 * Operators: = != &gt; &gt;= &lt; &lt;=, contains, and, or, not, parentheses.
 * {@code contains} is true when a list (a multi_choice answer) holds the value, or a text holds it.
 * A list compared with a number compares how many items it has: {@code line_items >= 5}.
 * Values: numbers, "text" or 'text', true, false, null, and field keys.
 * There are no function calls and nothing can change data, so a condition is always safe to run.
 * A comparison with an empty answer is false, except = null and != null.
 */
public final class Condition {

    private final String source;
    private final Node root;

    private Condition(String source, Node root) {
        this.source = source;
        this.root = root;
    }

    public static Condition parse(String source) {
        Parser p = new Parser(source);
        Node n = p.parseOr();
        p.expectEnd();
        return new Condition(source, n);
    }

    public String source() {
        return source;
    }

    public boolean test(Map<String, Object> answers) {
        return truthy(root.eval(answers));
    }

    /** Field keys the condition reads. */
    public Set<String> fieldKeys() {
        Set<String> keys = new LinkedHashSet<>();
        root.collect(keys);
        return keys;
    }

    // ---------------------------------------------------------------- evaluation

    static boolean truthy(Object v) {
        if (v == null) {
            return false;
        }
        if (v instanceof Boolean b) {
            return b;
        }
        if (v instanceof String s) {
            return !s.isEmpty();
        }
        if (v instanceof BigDecimal d) {
            return d.signum() != 0;
        }
        if (v instanceof List<?> l) {
            return !l.isEmpty();
        }
        return true;
    }

    static Object normalize(Object v) {
        if (v instanceof BigDecimal) {
            return v;
        }
        if (v instanceof Number n) {
            return new BigDecimal(n.toString());
        }
        if (v instanceof String s && s.isEmpty()) {
            return null;
        }
        if (v instanceof List<?> l && l.isEmpty()) {
            return null;
        }
        return v;
    }

    static boolean compare(String op, Object left, Object right) {
        Object a = normalize(left);
        Object b = normalize(right);
        if (op.equals("=")) {
            return equal(a, b);
        }
        if (op.equals("!=")) {
            return !equal(a, b);
        }
        if (a == null || b == null) {
            return false;
        }
        if (op.equals("contains")) {
            if (a instanceof List<?> l) {
                return l.stream().anyMatch(x -> equal(normalize(x), b));
            }
            return a.toString().contains(b.toString());
        }
        if (a instanceof List<?> l && b instanceof BigDecimal) {
            a = new BigDecimal(l.size());
        }
        int c;
        if (a instanceof BigDecimal x && b instanceof BigDecimal y) {
            c = x.compareTo(y);
        } else if (a instanceof String x && b instanceof String y) {
            c = x.compareTo(y); // ISO dates compare correctly as text
        } else {
            return false;
        }
        return switch (op) {
            case ">" -> c > 0;
            case ">=" -> c >= 0;
            case "<" -> c < 0;
            case "<=" -> c <= 0;
            default -> throw new IllegalStateException(op);
        };
    }

    private static boolean equal(Object a, Object b) {
        if (a instanceof List<?> l && b instanceof BigDecimal y) {
            return new BigDecimal(l.size()).compareTo(y) == 0;
        }
        if (a instanceof BigDecimal x && b instanceof BigDecimal y) {
            return x.compareTo(y) == 0;
        }
        return Objects.equals(a, b);
    }

    // ---------------------------------------------------------------- tree

    private interface Node {
        Object eval(Map<String, Object> answers);

        default void collect(Set<String> keys) {
        }
    }

    private record Literal(Object value) implements Node {
        public Object eval(Map<String, Object> answers) {
            return value;
        }
    }

    private record FieldRef(String key) implements Node {
        public Object eval(Map<String, Object> answers) {
            return answers.get(key);
        }

        public void collect(Set<String> keys) {
            keys.add(key);
        }
    }

    private record Not(Node inner) implements Node {
        public Object eval(Map<String, Object> answers) {
            return !truthy(inner.eval(answers));
        }

        public void collect(Set<String> keys) {
            inner.collect(keys);
        }
    }

    private record Logical(boolean and, List<Node> parts) implements Node {
        public Object eval(Map<String, Object> answers) {
            for (Node p : parts) {
                boolean v = truthy(p.eval(answers));
                if (and && !v) {
                    return false;
                }
                if (!and && v) {
                    return true;
                }
            }
            return and;
        }

        public void collect(Set<String> keys) {
            parts.forEach(p -> p.collect(keys));
        }
    }

    private record Comparison(String op, Node left, Node right) implements Node {
        public Object eval(Map<String, Object> answers) {
            return compare(op, left.eval(answers), right.eval(answers));
        }

        public void collect(Set<String> keys) {
            left.collect(keys);
            right.collect(keys);
        }
    }

    // ---------------------------------------------------------------- parser

    private static final class Parser {
        private final String src;
        private int pos;

        Parser(String src) {
            if (src == null || src.isBlank()) {
                throw new ConditionException("The condition is empty");
            }
            this.src = src;
        }

        Node parseOr() {
            List<Node> parts = new ArrayList<>();
            parts.add(parseAnd());
            while (keyword("or")) {
                parts.add(parseAnd());
            }
            return parts.size() == 1 ? parts.get(0) : new Logical(false, parts);
        }

        Node parseAnd() {
            List<Node> parts = new ArrayList<>();
            parts.add(parseNot());
            while (keyword("and")) {
                parts.add(parseNot());
            }
            return parts.size() == 1 ? parts.get(0) : new Logical(true, parts);
        }

        Node parseNot() {
            if (keyword("not")) {
                return new Not(parseNot());
            }
            return parseComparison();
        }

        Node parseComparison() {
            Node left = parsePrimary();
            skipSpace();
            for (String op : List.of(">=", "<=", "!=", "=", ">", "<")) {
                if (src.startsWith(op, pos)) {
                    pos += op.length();
                    Node right = parsePrimary();
                    return new Comparison(op, left, right);
                }
            }
            if (keyword("contains")) {
                return new Comparison("contains", left, parsePrimary());
            }
            return left;
        }

        Node parsePrimary() {
            skipSpace();
            if (pos >= src.length()) {
                throw error("Something is missing at the end");
            }
            char c = src.charAt(pos);
            if (c == '(') {
                pos++;
                Node inner = parseOr();
                skipSpace();
                if (pos >= src.length() || src.charAt(pos) != ')') {
                    throw error("A closing bracket is missing");
                }
                pos++;
                return inner;
            }
            if (c == '"' || c == '\'') {
                int end = src.indexOf(c, pos + 1);
                if (end < 0) {
                    throw error("A quote is not closed");
                }
                String text = src.substring(pos + 1, end);
                pos = end + 1;
                return new Literal(text);
            }
            if (Character.isDigit(c) || (c == '-' && pos + 1 < src.length() && Character.isDigit(src.charAt(pos + 1)))) {
                int start = pos++;
                while (pos < src.length() && (Character.isDigit(src.charAt(pos)) || src.charAt(pos) == '.' || src.charAt(pos) == '_')) {
                    pos++;
                }
                return new Literal(new BigDecimal(src.substring(start, pos).replace("_", "")));
            }
            if (Character.isLetter(c) || c == '_') {
                int start = pos;
                while (pos < src.length() && (Character.isLetterOrDigit(src.charAt(pos)) || src.charAt(pos) == '_')) {
                    pos++;
                }
                String word = src.substring(start, pos);
                return switch (word) {
                    case "true" -> new Literal(Boolean.TRUE);
                    case "false" -> new Literal(Boolean.FALSE);
                    case "null", "empty" -> new Literal(null);
                    case "and", "or", "not", "contains" -> throw error("'" + word + "' is in the wrong place");
                    default -> new FieldRef(word);
                };
            }
            throw error("Unexpected '" + c + "'");
        }

        boolean keyword(String word) {
            skipSpace();
            int end = pos + word.length();
            if (src.regionMatches(true, pos, word, 0, word.length())
                    && (end == src.length() || !(Character.isLetterOrDigit(src.charAt(end)) || src.charAt(end) == '_'))) {
                pos = end;
                return true;
            }
            return false;
        }

        void expectEnd() {
            skipSpace();
            if (pos < src.length()) {
                throw error("Unexpected text '" + src.substring(pos) + "'");
            }
        }

        void skipSpace() {
            while (pos < src.length() && Character.isWhitespace(src.charAt(pos))) {
                pos++;
            }
        }

        ConditionException error(String message) {
            return new ConditionException(message + " in condition: " + src);
        }
    }

    public static final class ConditionException extends RuntimeException {
        public ConditionException(String message) {
            super(message);
        }
    }
}
