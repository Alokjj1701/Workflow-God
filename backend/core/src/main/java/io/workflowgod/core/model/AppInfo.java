package io.workflowgod.core.model;

import java.util.List;

public record AppInfo(
        String key,
        String name,
        String description,
        String start,
        String caseTitle,
        List<String> whoCanStart,
        List<String> admins) {
}
