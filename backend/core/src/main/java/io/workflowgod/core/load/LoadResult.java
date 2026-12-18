package io.workflowgod.core.load;

import io.workflowgod.core.model.AppDefinition;

import java.util.List;

/** The app (when it could be read) and every problem found while reading it. */
public record LoadResult(AppDefinition app, List<Problem> problems) {

    public boolean ok() {
        return app != null && problems.stream().noneMatch(Problem::isError);
    }

    public List<Problem> errors() {
        return problems.stream().filter(Problem::isError).toList();
    }
}
