package dev.bstdlss.update;

import dev.bstdlss.BstDlssMod;
import dev.bstdlss.config.BstDlssConfig;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Asynchronous, fail-safe Modrinth Update Checker for BST DLSS.
 * Queries official Modrinth API without blocking startup and safely degrades when offline.
 */
public final class UpdateChecker {
    public static final String MODRINTH_PROJECT_URL = "https://modrinth.com/mod/bst-dlss";
    public static final String MODRINTH_VERSIONS_PAGE = "https://modrinth.com/mod/bst-dlss/versions";
    private static final String MODRINTH_API_URL = "https://api.modrinth.com/v2/project/bHN3o5dX/version";

    private static volatile boolean checkStarted = false;
    private static volatile boolean checkFinished = false;
    private static volatile boolean updateAvailable = false;
    private static volatile String latestVersion = BstDlssMod.VERSION;
    private static volatile String latestChangelogName = "";

    private static final Pattern VERSION_NUMBER_PATTERN = Pattern.compile("\"version_number\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern NAME_PATTERN = Pattern.compile("\"name\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern STATUS_PATTERN = Pattern.compile("\"status\"\\s*:\\s*\"([^\"]+)\"");

    private UpdateChecker() {
    }

    public static synchronized void startAsync() {
        if (!BstDlssConfig.get().isCheckUpdates() || checkStarted) {
            return;
        }
        checkStarted = true;
        Thread t = new Thread(UpdateChecker::runCheck, "BstDlss-UpdateChecker");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    private static void runCheck() {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(MODRINTH_API_URL);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(4000);
            conn.setRequestProperty("User-Agent", "NeoNesh/BST-DLSS/" + BstDlssMod.VERSION + " (Forge)");
            conn.setRequestProperty("Accept", "application/json");

            int code = conn.getResponseCode();
            if (code >= 200 && code < 300) {
                StringBuilder sb = new StringBuilder();
                try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        sb.append(line);
                    }
                }
                parseAndEvaluateResponse(sb.toString(), BstDlssMod.VERSION);
            }
        } catch (Throwable ignored) {
            // Silently ignore offline / firewall errors
        } finally {
            if (conn != null) {
                try {
                    conn.disconnect();
                } catch (Throwable ignored) {
                }
            }
            checkFinished = true;
        }
    }

    /**
     * Parses Modrinth /v2/project/{id}/version JSON array response and determines if a newer version exists.
     * Public for deterministic unit testing without network calls.
     */
    public static boolean parseAndEvaluateResponse(String jsonArray, String currentVersion) {
        if (jsonArray == null || jsonArray.trim().isEmpty()) {
            return false;
        }

        // Split top-level version objects cleanly by searching "version_number" occurrences
        Matcher verMatcher = VERSION_NUMBER_PATTERN.matcher(jsonArray);
        String bestVer = currentVersion;
        String bestName = "";
        boolean foundNewer = false;

        while (verMatcher.find()) {
            String candidateVer = verMatcher.group(1);
            int objEnd = findObjectEnd(jsonArray, verMatcher.end());
            int objStart = findObjectStart(jsonArray, verMatcher.start());
            String slice = (objStart >= 0 && objEnd > objStart) ? jsonArray.substring(objStart, objEnd) : jsonArray;

            // Skip archived or unlisted versions
            Matcher statusMatcher = STATUS_PATTERN.matcher(slice);
            if (statusMatcher.find()) {
                String status = statusMatcher.group(1);
                if ("archived".equalsIgnoreCase(status) || "draft".equalsIgnoreCase(status)) {
                    continue;
                }
            }

            if (compareSemver(candidateVer, bestVer) > 0) {
                bestVer = candidateVer;
                foundNewer = true;
                Matcher nameMatcher = NAME_PATTERN.matcher(slice);
                if (nameMatcher.find()) {
                    bestName = nameMatcher.group(1);
                }
            }
        }

        if (foundNewer) {
            latestVersion = bestVer;
            latestChangelogName = bestName;
            updateAvailable = true;
            System.out.println("[BST DLSS] New update available: v" + bestVer + " (current: v" + currentVersion + ") -> " + MODRINTH_VERSIONS_PAGE);
        }
        checkFinished = true;
        return foundNewer;
    }

    private static int findObjectStart(String s, int from) {
        int idx = s.lastIndexOf("\"game_versions\"", from);
        if (idx >= 0) return idx;
        return Math.max(0, from - 300);
    }

    private static int findObjectEnd(String s, int from) {
        int idx = s.indexOf("\"dependencies\"", from);
        if (idx >= 0) return Math.min(s.length(), idx + 40);
        return Math.min(s.length(), from + 600);
    }

    /**
     * Compares two semantic version strings (e.g. "1.2.0" vs "1.1.0", "1.10.0" vs "1.2.5", "1.2.0-mc1.20.1").
     * Returns > 0 if v1 > v2, < 0 if v1 < v2, 0 if equal.
     */
    public static int compareSemver(String v1, String v2) {
        int[] a = parseVersionParts(v1);
        int[] b = parseVersionParts(v2);
        int len = Math.max(a.length, b.length);
        for (int i = 0; i < len; i++) {
            int pa = (i < a.length) ? a[i] : 0;
            int pb = (i < b.length) ? b[i] : 0;
            if (pa != pb) {
                return Integer.compare(pa, pb);
            }
        }
        return 0;
    }

    private static int[] parseVersionParts(String raw) {
        if (raw == null || raw.isEmpty()) return new int[]{0, 0, 0};
        String clean = raw.trim();
        if (clean.startsWith("v") || clean.startsWith("V")) {
            clean = clean.substring(1);
        }
        int dash = clean.indexOf('-');
        if (dash > 0) {
            clean = clean.substring(0, dash);
        }
        String[] parts = clean.split("\\.");
        int[] nums = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try {
                nums[i] = Integer.parseInt(parts[i].replaceAll("[^0-9]", ""));
            } catch (NumberFormatException e) {
                nums[i] = 0;
            }
        }
        return nums;
    }

    public static boolean isCheckFinished() { return checkFinished; }
    public static boolean isUpdateAvailable() { return updateAvailable; }
    public static String getLatestVersion() { return latestVersion; }
    public static String getLatestChangelogName() { return latestChangelogName; }

    public static void resetForTesting() {
        checkStarted = false;
        checkFinished = false;
        updateAvailable = false;
        latestVersion = BstDlssMod.VERSION;
        latestChangelogName = "";
    }
}
