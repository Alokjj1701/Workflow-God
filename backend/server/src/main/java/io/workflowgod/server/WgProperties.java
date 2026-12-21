package io.workflowgod.server;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;

/**
 * @param appDir           run only this app folder (mainly for tests); empty to run every app in {@code appsDir}
 * @param appsDir          the folder holding one sub-folder per app
 * @param fileDir          where attachments are kept
 * @param seedSampleUsers  on start, add each app's sample-users.yaml people to the user directory as test users.
 *                         Off unless set; the {@code dev} profile turns it on, because they share one known password
 * @param samplePassword   the password those sample people get (local testing only)
 * @param adminPassword    the first admin's password, used only when the directory has no admin yet
 * @param sessionHours     how long a sign-in lasts without use
 * @param secureCookies    mark the sign-in cookie Secure (set true behind HTTPS)
 * @param emailGroupTasks  email every member of a group when a task lands in its queue (in-app notices are always made)
 * @param loginFailuresPerAddress wrong passwords allowed from one network address in 10 minutes (default 20)
 * @param uploadTypes      file extensions people may upload, comma separated (empty: the safe default list)
 * @param uploadMaxMb      largest upload in MB (default 25)
 * @param timeZone         the organisation's time zone, for dates such as out-of-office days (default: the server's)
 */
@ConfigurationProperties("workflow-god")
public record WgProperties(String appDir, String appsDir, String fileDir, Boolean seedSampleUsers, String samplePassword,
                           String adminPassword, Integer sessionHours, Boolean secureCookies, Boolean emailGroupTasks,
                           Integer loginFailuresPerAddress, String uploadTypes, Integer uploadMaxMb, String timeZone) {

    public Path filePath() {
        return Path.of(fileDir).toAbsolutePath().normalize();
    }

    public boolean seed() {
        return Boolean.TRUE.equals(seedSampleUsers);
    }

    public String samplePasswordOrDefault() {
        return samplePassword == null || samplePassword.isBlank() ? "Workflow-God-1" : samplePassword;
    }

    public int sessionHoursOrDefault() {
        return sessionHours == null || sessionHours < 1 ? 12 : sessionHours;
    }

    public boolean secure() {
        return Boolean.TRUE.equals(secureCookies);
    }

    public boolean emailGroups() {
        return emailGroupTasks == null || emailGroupTasks;
    }

    public int loginFailuresPerAddressOrDefault() {
        return loginFailuresPerAddress == null || loginFailuresPerAddress < 1 ? 20 : loginFailuresPerAddress;
    }

    public int uploadMaxMbOrDefault() {
        return uploadMaxMb == null || uploadMaxMb < 1 ? 25 : uploadMaxMb;
    }

    public java.time.ZoneId zone() {
        return timeZone == null || timeZone.isBlank() ? java.time.ZoneId.systemDefault() : java.time.ZoneId.of(timeZone.strip());
    }
}
