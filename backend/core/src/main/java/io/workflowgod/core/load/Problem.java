package io.workflowgod.core.load;

/** Something wrong (an error) or worth a look (a warning) in an app's files. */
public record Problem(Severity severity, String file, String where, String message) {

    public enum Severity { ERROR, WARNING }

    public static Problem error(String file, String where, String message) {
        return new Problem(Severity.ERROR, file, where, message);
    }

    public static Problem warning(String file, String where, String message) {
        return new Problem(Severity.WARNING, file, where, message);
    }

    public boolean isError() {
        return severity == Severity.ERROR;
    }

    @Override
    public String toString() {
        String place = file == null ? "" : file + (where == null || where.isEmpty() ? "" : " at " + where) + ": ";
        return (isError() ? "Error: " : "Warning: ") + place + message;
    }
}
