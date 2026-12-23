package io.workflowgod.server;

/** Search boxes: what someone typed, as a SQL LIKE pattern that matches it anywhere, taken literally. */
public final class Like {

    private Like() {
    }

    /** "50%_off" finds titles containing exactly "50%_off": the wildcards and the escape character are escaped. */
    public static String anywhere(String typed) {
        String t = typed == null ? "" : typed.strip();
        return "%" + t.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }
}
