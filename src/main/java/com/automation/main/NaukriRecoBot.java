package com.automation.main;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.WindowType;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.support.ui.WebDriverWait;

public class NaukriRecoBot {

    static final String RECO_URL = "https://www.naukri.com/mnjuser/recommendedjobs";

    // tab wrapper ids: Handpicked, Preferences, You might like
    // "apply" (Applies) lists jobs you already applied to, so it is left out
    static final String[] TABS = { "RecoCID_recommended", "preference", "similar_jobs" };

    // job pages always have this in the url, so this works even if card classes change
    static final String JOB_ANCHOR = "a[href*='/job-listings-']";

    static void log(String msg) {
        System.out.println("[RecoBot] " + msg);
    }

    // standalone run
    public static void main(String[] args) throws Exception {
        run();
    }

    // called by NaukriRunner
    public static void run() throws Exception {
        String user = System.getenv("NAUKRI_USER");
        String pass = System.getenv("NAUKRI_PASS");
        if (user == null || pass == null)
            throw new RuntimeException("Set NAUKRI_USER and NAUKRI_PASS env vars");
        NaukriBot.profile = Files.readString(Path.of(NaukriBot.PROFILE_FILE));

        ChromeOptions opt = new ChromeOptions();
        opt.addArguments("user-data-dir=" + System.getenv().getOrDefault("BOT_HOME", System.getProperty("user.home")) + "/naukri-bot-profile");
        opt.addArguments("--no-sandbox", "--disable-dev-shm-usage", "--disable-gpu");
        if (NaukriBot.HEADLESS) {
            opt.addArguments("--headless=new", "--window-size=1920,1080");
        } else {
            opt.addArguments("--start-maximized");
        }
        WebDriver d = new ChromeDriver(opt);
        WebDriverWait wait = new WebDriverWait(d, Duration.ofSeconds(15));
        JavascriptExecutor js = (JavascriptExecutor) d;

        try {
            log("Logging in");
            NaukriBot.login(d, wait, user, pass);

            log("Opening " + RECO_URL);
            d.get(RECO_URL);
            NaukriBot.pause(4000, 6000);
            String listTab = d.getWindowHandle();

            int applied = 0;
            Set<String> seen = new HashSet<>();

            for (String tabId : TABS) {
                if (applied >= NaukriBot.MAX_APPLIES) {
                    log("Apply limit reached (" + NaukriBot.MAX_APPLIES + "), stopping");
                    break;
                }

                List<WebElement> tab = d.findElements(By.cssSelector("#" + tabId + " button"));
                if (tab.isEmpty()) {
                    log("Tab not found: " + tabId);
                    NaukriBot.shot(d, "reco_tab_missing");
                    continue;
                }
                String tabName = tab.get(0).getText().trim();
                js.executeScript("arguments[0].click();", tab.get(0));
                log("=== Tab: " + tabName + " ===");
                NaukriBot.pause(3000, 5000);

                List<String> links = collectLinks(d, js, seen);
                log(tabName + ": " + links.size() + " new jobs");

                int n = 0;
                for (String link : links) {
                    if (applied >= NaukriBot.MAX_APPLIES) break;
                    n++;
                    log("[" + tabName + " " + n + "/" + links.size() + "] " + link);
                    d.switchTo().newWindow(WindowType.TAB);          // job opens in its own tab
                    try {
                        if (NaukriBot.applyTo(d, wait, link)) {
                            applied++;
                            log("Applied so far: " + applied + "/" + NaukriBot.MAX_APPLIES);
                        }
                    } catch (Exception ex) {
                        log("Error on " + link + " : " + ex.getMessage());
                        NaukriBot.shot(d, "reco_error");
                    } finally {
                        d.close();
                        d.switchTo().window(listTab);
                    }
                    NaukriBot.pause(4000, 9000);
                }
            }
            log("Done. Recommended jobs applied: " + applied);
        } finally {
            d.quit();
            log("Browser closed");
        }
    }

    // scroll down until no more jobs load, then return the new job links
    static List<String> collectLinks(WebDriver d, JavascriptExecutor js, Set<String> seen) throws Exception {
        int last = -1;
        for (int i = 0; i < 10; i++) {
            js.executeScript("window.scrollTo(0, document.body.scrollHeight);");
            NaukriBot.pause(1500, 2500);
            int count = d.findElements(By.cssSelector(JOB_ANCHOR)).size();
            if (count == last) break;                                // nothing new loaded
            last = count;
        }
        js.executeScript("window.scrollTo(0, 0);");

        List<String> links = new ArrayList<>();
        for (WebElement e : d.findElements(By.cssSelector(JOB_ANCHOR))) {
            String href = e.getDomProperty("href");
            if (href != null && seen.add(href)) links.add(href);
        }
        return links;
    }
}