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
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Scanner;
import java.util.Set;

import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.OutputType;
import org.openqa.selenium.TakesScreenshot;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.WindowType;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.support.ui.ExpectedConditions;
import org.openqa.selenium.support.ui.WebDriverWait;

import com.fasterxml.jackson.databind.ObjectMapper;

public class NaukriBot {

    // ---------- config ----------
    static final String SEARCH_URL =
        "https://www.naukri.com/java-full-stack-developer-java-spring-boot-developer-java-microservices-developer-jobs-in-bengaluru"
        + "?k=java+full+stack+developer%2C+java+spring+boot+developer%2C+java+microservices+developer"
        + "&l=bengaluru&nignbevent_src=jobsearchDeskGNB&experience=2&jobAge=7";

    static final boolean HEADLESS = false;                // headless can make Naukri return no jobs; use xvfb for background runs
    static final int MAX_APPLIES = 10;                    // keep low
    static final int MAX_PAGES = 30;                      // safety limit
    static final String MODEL = "llama3.1:8b";
    static final String PROFILE_FILE = "profile";         // use "profile.txt" if that's your file name
    static final String COMPANY_LOG = "company_site_jobs.log";

    // selectors: Naukri changes these, fix here if something breaks
    static final String JOB_LINK    = "a.title";                           // fallback: "a[href*='/job-listings-']"
    static final String APPLY_BTN   = "apply-button";                      // id
    static final String COMPANY_BTN = "company-site-button";               // id
    static final String APPLIED_TAG = "already-applied";                   // id
    static final String MATCH_BLOCK = "[class*='MS__details']";
    static final String NEXT_BTN    = "//div[contains(@class,'pagination')]//a[.//span[normalize-space()='Next']]";
    static final String BOT_MSG     = ".botMsg";
    static final String CHAT_INPUT  = "div[contenteditable='true']";
    static final String CHAT_SEND   = ".sendMsg";
    static final String RADIO_ITEM  = ".ssrc__radio-btn-container";        // one radio option
    static final String RADIO_LABEL = ".ssrc__label";                      // radio option text
    static final String RADIO_INPUT = "input.ssrc__radio";                 // the real radio input

    static final ObjectMapper M = new ObjectMapper();
    static final HttpClient HTTP = HttpClient.newHttpClient();
    static final Random R = new Random();
    static String profile;

    // counters for the summary line (reset at the start of nakuriBot)
    static int cntSkipped = 0;
    static int cntCompanySite = 0;

    // ---------- logging ----------
    static void log(String msg) {
        System.out.println("[NaukriBot] " + msg);
    }

    static boolean skip(String reason, String link) {
        cntSkipped++;
        log("Skip (" + reason + "): " + link);
        return false;
    }

    // ---------- Chrome options (shared setup) ----------
    static ChromeOptions chromeOptions() {
        ChromeOptions opt = new ChromeOptions();
        opt.addArguments("user-data-dir=" + System.getenv().getOrDefault("BOT_HOME", System.getProperty("user.home")) + "/naukri-bot-profile");
        opt.addArguments("--no-sandbox", "--disable-dev-shm-usage", "--disable-gpu");
        if (HEADLESS) {
            opt.addArguments("--headless=new", "--window-size=1920,1080");
        } else {
            opt.addArguments("--start-maximized");
        }
        return opt;
    }

    // standalone run
    public static void main(String[] args) throws Exception {
        nakuriBot();
    }

    // called by NaukriRunner (search results flow)
    public static void nakuriBot() throws Exception {
        String user = System.getenv("NAUKRI_USER");
        String pass = System.getenv("NAUKRI_PASS");
        if (user == null || pass == null) throw new RuntimeException("Set NAUKRI_USER and NAUKRI_PASS env vars");
        profile = Files.readString(Path.of(PROFILE_FILE));

        cntSkipped = 0;
        cntCompanySite = 0;
        log("Starting search flow (max applies " + MAX_APPLIES + ", max pages " + MAX_PAGES + ", headless " + HEADLESS + ")");

        WebDriver d = new ChromeDriver(chromeOptions());
        WebDriverWait wait = new WebDriverWait(d, Duration.ofSeconds(15));

        try {
            login(d, wait, user, pass);

            log("Opening search URL");
            d.get(SEARCH_URL);
            String listTab = d.getWindowHandle();          // this tab stays on the list
            int applied = 0;
            int checked = 0;
            Set<String> seen = new HashSet<>();

            for (int page = 1; page <= MAX_PAGES && applied < MAX_APPLIES; page++) {
                try {
                    wait.until(ExpectedConditions.presenceOfElementLocated(By.cssSelector(JOB_LINK)));
                } catch (Exception e) {
                    log("No jobs on page " + page + ", stopping");
                    log("URL: " + d.getCurrentUrl());
                    log("Title: " + d.getTitle());
                    shot(d, "naukri_nojobs");
                    break;
                }
                log("Page " + page + " URL: " + d.getCurrentUrl());

                List<String> links = new ArrayList<>();
                for (WebElement e : d.findElements(By.cssSelector(JOB_LINK))) {
                    String href = e.getDomProperty("href");
                    if (href != null && seen.add(href)) links.add(href);
                }
                log("Page " + page + ": " + links.size() + " new jobs");

                if (links.isEmpty()) {
                    log("No new jobs, stopping");
                    break;
                }

                int n = 0;
                for (String link : links) {
                    if (applied >= MAX_APPLIES) break;
                    n++;
                    checked++;
                    log("[Page " + page + " job " + n + "/" + links.size() + "] " + link);
                    d.switchTo().newWindow(WindowType.TAB);          // job opens in its own tab
                    try {
                        if (applyTo(d, wait, link)) {
                            applied++;
                            log("Applied so far: " + applied + "/" + MAX_APPLIES);
                        }
                    } catch (Exception ex) {
                        log("Error on " + link + " : " + ex.getMessage());
                        shot(d, "naukri_error");
                    } finally {
                        d.close();
                        d.switchTo().window(listTab);                // back to the list page
                    }
                    pause(4000, 9000);
                }

                if (applied >= MAX_APPLIES) {
                    log("Apply limit reached (" + MAX_APPLIES + "), stopping");
                    break;
                }
                if (!goNext(d, wait)) {
                    log("No more pages");
                    break;
                }
                pause(3000, 6000);
            }
            log("Done. Search jobs: applied " + applied + ", skipped " + cntSkipped
                    + ", company-site logged " + cntCompanySite + ", checked " + checked);
        } finally {
            d.quit();
            log("Browser closed");
        }
    }

    // ---------- screenshot (handy when something fails) ----------
    static void shot(WebDriver d, String name) {
        try {
            byte[] png = ((TakesScreenshot) d).getScreenshotAs(OutputType.BYTES);
            Files.write(Path.of(name + ".png"), png);
            log("Screenshot saved: " + name + ".png");
        } catch (Exception ignored) { }
    }

    // ---------- click the Next button ----------
    static boolean goNext(WebDriver d, WebDriverWait wait) {
        List<WebElement> next = d.findElements(By.xpath(NEXT_BTN));
        if (next.isEmpty() || "true".equals(next.get(0).getDomAttribute("aria-disabled"))) return false;

        WebElement firstJob = d.findElement(By.cssSelector(JOB_LINK));
        JavascriptExecutor js = (JavascriptExecutor) d;
        js.executeScript("arguments[0].scrollIntoView({block:'center'});", next.get(0));
        try { pause(800, 1500); } catch (InterruptedException ignored) { }
        js.executeScript("arguments[0].click();", next.get(0));
        try {
            wait.until(ExpectedConditions.stalenessOf(firstJob));   // old list gone = new page loaded
            return true;
        } catch (Exception e) {
            log("Next click did not change the page");
            return false;
        }
    }

    // ---------- login (only if session expired) ----------
    static void login(WebDriver d, WebDriverWait wait, String user, String pass) throws Exception {
        d.get("https://www.naukri.com/mnjuser/homepage");
        pause(3000, 5000);
        if (!d.getCurrentUrl().contains("nlogin")) {
            log("Already logged in");
            return;
        }
        log("Session expired, logging in");
        d.get("https://www.naukri.com/nlogin/login");
        WebElement u = wait.until(ExpectedConditions.visibilityOfElementLocated(By.id("usernameField")));
        u.sendKeys(user);
        d.findElement(By.id("passwordField")).sendKeys(pass);
        d.findElement(By.cssSelector("button[type='submit']")).click();
        pause(4000, 6000);
        if (d.getCurrentUrl().contains("nlogin")) {
            shot(d, "naukri_login");
            if (HEADLESS) {
                throw new RuntimeException("Login needs OTP/captcha. Set HEADLESS=false, log in once, then switch back.");
            }
            log("Login failed or needs OTP/captcha. Finish it in the browser, then press Enter");
            new Scanner(System.in).nextLine();
        } else {
            log("Login successful");
        }
    }

    // ---------- match check (green tick next to the label) ----------
    static boolean isMatch(WebDriver d, String label) {
        String xp = "//div[contains(@class,'MS__details')]"
                  + "[.//span[normalize-space()='" + label + "']]"
                  + "//i[contains(@class,'check_circle')]";
        return !d.findElements(By.xpath(xp)).isEmpty();
    }

    // ---------- company-site log ----------
    static void logCompanySite(WebDriver d, String link) throws Exception {
        Path log = Path.of(COMPANY_LOG);
        if (Files.exists(log) && Files.readString(log).contains(link)) return;   // no duplicates
        String time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
        String line = time + " | " + d.getTitle() + " | " + link + System.lineSeparator();
        Files.writeString(log, line, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    // ---------- chatbot helpers ----------
    static WebElement visibleTextInput(WebDriver d) {
        for (WebElement e : d.findElements(By.cssSelector(CHAT_INPUT))) {
            if (e.isDisplayed()) return e;
        }
        return null;
    }

    // JS click: the normal click gets blocked by the overlay on top of the send button
    static void clickSend(WebDriver d) {
        JavascriptExecutor js = (JavascriptExecutor) d;
        List<WebElement> all = d.findElements(By.cssSelector(CHAT_SEND));
        for (WebElement s : all) {
            if (s.isDisplayed()) {
                js.executeScript("arguments[0].click();", s);
                return;
            }
        }
        if (!all.isEmpty()) js.executeScript("arguments[0].click();", all.get(all.size() - 1));
    }

    static String askOllamaChoice(String question, List<String> options) throws Exception {
        String q = question + "\nOptions:\n- " + String.join("\n- ", options)
                 + "\nReply with exactly one option text from the list above, nothing else. If unsure reply UNKNOWN.";
        String ans = askOllama(q);
        if (ans == null) return null;
        for (String o : options) {                         // exact match first
            if (o.equalsIgnoreCase(ans.trim())) return o;
        }
        for (String o : options) {                         // then loose match
            if (ans.toLowerCase().contains(o.toLowerCase())) return o;
        }
        return null;
    }

    // ---------- apply (also used by NaukriRecoBot) ----------
    static boolean applyTo(WebDriver d, WebDriverWait wait, String link) throws Exception {
        d.get(link);
        pause(3000, 5000);

        try {
            wait.until(ExpectedConditions.presenceOfElementLocated(By.cssSelector(MATCH_BLOCK)));
        } catch (Exception e) {
            return skip("no match score shown", link);
        }
        if (!isMatch(d, "Keyskills") || !isMatch(d, "Location") || !isMatch(d, "Work Experience")) {
            return skip("keyskills/location/experience not matched", link);
        }

        if (!d.findElements(By.id(APPLIED_TAG)).isEmpty()) {
            return skip("already applied", link);
        }
        if (!d.findElements(By.id(COMPANY_BTN)).isEmpty()) {
            logCompanySite(d, link);
            cntCompanySite++;
            log("Logged (apply on company site): " + link);
            return false;
        }
        List<WebElement> btn = d.findElements(By.id(APPLY_BTN));
        if (btn.isEmpty()) {
            return skip("no apply button found", link);
        }
        log("Match OK, clicking Apply");
        btn.get(0).click();
        pause(2000, 3000);

        // questionnaire loop (text and radio questions)
        JavascriptExecutor js = (JavascriptExecutor) d;
        for (int i = 0; i < 10; i++) {
            List<WebElement> msgs = d.findElements(By.cssSelector(BOT_MSG));
            if (msgs.isEmpty()) break;                             // no (more) questions
            String question = msgs.get(msgs.size() - 1).getText().trim();

            WebElement textBox = visibleTextInput(d);
            List<WebElement> radios = new ArrayList<>();
            for (WebElement r : d.findElements(By.cssSelector(RADIO_ITEM))) {
                if (r.isDisplayed()) radios.add(r);
            }

            if (textBox != null) {                                 // text question
                String ans = askOllama(question);
                if (ans == null) {
                    return skip("UNKNOWN answer for: " + question, link);
                }
                textBox.sendKeys(ans);

            } else if (!radios.isEmpty()) {                        // radio question
                List<String> options = new ArrayList<>();
                for (WebElement r : radios) {
                    options.add(r.findElement(By.cssSelector(RADIO_LABEL)).getText().trim());
                }
                String choice = askOllamaChoice(question, options);
                if (choice == null) {
                    return skip("no safe radio answer for: " + question + " " + options, link);
                }
                WebElement input = radios.get(options.indexOf(choice)).findElement(By.cssSelector(RADIO_INPUT));
                js.executeScript("arguments[0].click();", input);
                log("Picked: " + choice);
                pause(500, 1000);

            } else {
                return skip("unknown question type: " + question, link);
            }

            clickSend(d);
            pause(2000, 3500);
        }
        log("Applied (verify in Naukri): " + link);
        return true;
    }

    // ---------- Ollama ----------
    static String askOllama(String question) throws Exception {
    	String system = """
    		    You fill job application questions for a candidate. Use ONLY the profile below.
    		    Reply with the answer only. Numeric questions: just the number. Yes/No questions: Yes or No.
    		    Rule for "years of experience in <skill>" questions: if the skill is listed in the profile, use the
    		    years given there. If the skill or technology is NOT mentioned anywhere in the profile, the candidate
    		    has no experience with it: answer 0, or choose the "No experience" option when options are given.
    		    For any other question, if the profile does not clearly contain the answer, reply exactly: UNKNOWN
    		    Never guess.

    		    PROFILE:
    		    """ + profile;

        Map<String, Object> body = Map.of(
            "model", MODEL,
            "stream", false,
            "keep_alive", "30m",
            "options", Map.of("temperature", 0, "num_predict", 30),
            "messages", List.of(
                Map.of("role", "system", "content", system),
                Map.of("role", "user", "content", question))
        );
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://localhost:11434/api/chat"))
            .header("content-type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(M.writeValueAsString(body)))
            .build();
        String res = HTTP.send(req, HttpResponse.BodyHandlers.ofString()).body();
        String ans = M.readTree(res).path("message").path("content").asText().trim();
        log("Q: " + question + "  ->  A: " + ans);
        return (ans.isEmpty() || ans.toUpperCase().contains("UNKNOWN")) ? null : ans;
    }

    static void pause(int minMs, int maxMs) throws InterruptedException {
        Thread.sleep(minMs + R.nextInt(maxMs - minMs));
    }
}