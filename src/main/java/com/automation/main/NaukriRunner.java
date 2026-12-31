package com.automation.main;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Runs the Naukri steps one by one:
 *   1. resume  -> NaukriResumeUpdater.run()
 *   2. reco    -> NaukriRecoBot.run()
 *   3. search  -> NaukriBot.nakuriBot()
 *
 * Env vars:
 *   NAUKRI_USER, NAUKRI_PASS  required
 *   RESUME_PATH               full path of the resume to upload (resume step is skipped if not set)
 *   BOT_STEPS                 optional, e.g. "resume,reco,search" (default) or "search"
 *   BOT_HOME                  optional, folder that holds naukri-bot-profile
 */
public class NaukriRunner {

    static final Path RUN_LOG = Path.of("bot_run.log");
    static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    interface Step { void run() throws Exception; }

    // ---------- logging (console + bot_run.log) ----------
    static void log(String level, String msg) {
        String line = LocalDateTime.now().format(TS) + " [" + level + "] [Runner] " + msg;
        System.out.println(line);
        try {
            Files.writeString(RUN_LOG, line + System.lineSeparator(),
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (Exception ignored) { }
    }

    static String fmt(Duration d) {
        return d.toMinutesPart() + "m " + d.toSecondsPart() + "s";
    }

    // ---------- checks ----------
    static boolean ollamaUp() {
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create("http://localhost:11434/api/tags"))
                    .timeout(Duration.ofSeconds(3)).GET().build();
            return HttpClient.newHttpClient().send(req, HttpResponse.BodyHandlers.discarding()).statusCode() == 200;
        } catch (Exception e) {
            return false;
        }
    }

    // ---------- run one step ----------
    static void runStep(String name, Step step, Map<String, String> results) {
        log("INFO", ">>> START  " + name);
        long t0 = System.currentTimeMillis();
        try {
            step.run();
            String took = fmt(Duration.ofMillis(System.currentTimeMillis() - t0));
            results.put(name, "OK (" + took + ")");
            log("INFO", "<<< DONE   " + name + " in " + took);
        } catch (Throwable ex) {
            String took = fmt(Duration.ofMillis(System.currentTimeMillis() - t0));
            String msg = String.valueOf(ex.getMessage()).split("\n")[0];
            results.put(name, "FAILED (" + took + "): " + msg);
            log("ERROR", "<<< FAILED " + name + " after " + took + " : " + msg);
        }
        try { NaukriBot.pause(5000, 8000); } catch (InterruptedException ignored) { }   // let Chrome release the profile lock
    }

    public static void main(String[] args) {
        Map<String, String> results = new LinkedHashMap<>();
        long start = System.currentTimeMillis();

        Set<String> steps = new HashSet<>(Arrays.asList(
                System.getenv().getOrDefault("BOT_STEPS", "resume,reco,search").toLowerCase().split("\\s*,\\s*")));
        log("INFO", "=========== Naukri run started ===========");
        log("INFO", "Steps enabled : " + steps);
        log("INFO", "Headless      : " + NaukriBot.HEADLESS);
        log("INFO", "Max applies   : " + NaukriBot.MAX_APPLIES + " per step");

        // ---------- preflight ----------
        boolean creds = System.getenv("NAUKRI_USER") != null && System.getenv("NAUKRI_PASS") != null;
        String resume = System.getenv("RESUME_PATH");
        boolean resumeOk = resume != null && Files.exists(Path.of(resume));
        boolean profileOk = Files.exists(Path.of(NaukriBot.PROFILE_FILE));
        boolean ollama = ollamaUp();

        log(creds ? "INFO" : "ERROR", "Naukri login vars : " + (creds ? "found" : "MISSING (NAUKRI_USER / NAUKRI_PASS)"));
        log(resumeOk ? "INFO" : "WARN", "Resume file        : " + (resumeOk ? resume : "not set / not found"));
        log(profileOk ? "INFO" : "WARN", "Profile file       : " + (profileOk ? NaukriBot.PROFILE_FILE : "MISSING"));
        log(ollama ? "INFO" : "WARN", "Ollama             : " + (ollama ? "running" : "NOT reachable at localhost:11434"));

        if (!creds) {
            log("ERROR", "Cannot continue without login variables");
            System.exit(1);
        }

        // ---------- step 1: resume ----------
        if (!steps.contains("resume")) {
            results.put("1. Resume update", "SKIPPED (not in BOT_STEPS)");
        } else if (!resumeOk) {
            results.put("1. Resume update", "SKIPPED (RESUME_PATH not set or file missing)");
            log("WARN", "Skipping resume update");
        } else {
            runStep("1. Resume update", NaukriResumeUpdater::run, results);
        }

        // ---------- step 2: recommended jobs ----------
        if (!steps.contains("reco")) {
            results.put("2. Recommended jobs", "SKIPPED (not in BOT_STEPS)");
        } else if (!profileOk || !ollama) {
            results.put("2. Recommended jobs", "SKIPPED (profile file or Ollama missing)");
            log("WARN", "Skipping recommended jobs: profile file or Ollama is missing");
        } else {
            runStep("2. Recommended jobs", NaukriRecoBot::run, results);
        }

        // ---------- step 3: search jobs ----------
        if (!steps.contains("search")) {
            results.put("3. Search jobs", "SKIPPED (not in BOT_STEPS)");
        } else if (!profileOk || !ollama) {
            results.put("3. Search jobs", "SKIPPED (profile file or Ollama missing)");
            log("WARN", "Skipping search jobs: profile file or Ollama is missing");
        } else {
            runStep("3. Search jobs", NaukriBot::nakuriBot, results);
        }

        // ---------- summary ----------
        log("INFO", "=========== SUMMARY ===========");
        boolean failed = false;
        for (Map.Entry<String, String> e : results.entrySet()) {
            log(e.getValue().startsWith("FAILED") ? "ERROR" : "INFO", String.format("%-22s %s", e.getKey(), e.getValue()));
            if (e.getValue().startsWith("FAILED")) failed = true;
        }
        log("INFO", "Total time: " + fmt(Duration.ofMillis(System.currentTimeMillis() - start)));
        log("INFO", "Company-site jobs saved to: " + NaukriBot.COMPANY_LOG);
        log("INFO", "=========== Naukri run finished ===========");

        System.exit(failed ? 1 : 0);        // exit explicitly so Selenium's lingering threads can't hang the run
    }
}