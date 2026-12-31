package com.automation.main;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import org.openqa.selenium.*;
import org.openqa.selenium.chrome.*;
import org.openqa.selenium.support.ui.Select;

public class LinkedInBot {

    // Easy Apply only, entry level (f_E=2), past week, Bengaluru. Use f_E=2%2C3 for entry + associate
    static final String SEARCH =
        "https://www.linkedin.com/jobs/search-results/?keywords=java%20full%20stack%20developer"
        + "&geoId=105214831&distance=25&f_AL=true&f_E=2&f_TPR=r604800&origin=JOB_SEARCH_PAGE_JOB_FILTER";

    static final int MAX_APPLIES = 8;          // keep low
    static final int MAX_PAGES = 5;
    static final String RESUME_NAME = "Sanjai_Prakash_CV";   // part of the resume file name to prefer

    static final String[] TITLE_MUST = { "java", "spring", "full stack", "fullstack", "full-stack",
        "backend", "back end", "back-end", "software engineer", "software developer", "sde", "react" };
    static final String[] TITLE_SKIP = { "senior", "sr.", "sr ", "lead", "principal", "staff", "architect",
        "manager", "consultant", "specialist", "sde 2", "sde-2", "sde ii", "sde 3", "python", "t24",
        "5-7", "ai engineer", "intern" };

    // selectors (class names are hashed on this layout, so use stable attributes)
    static final String CARD      = "div[role='button'][componentkey^='job-card-component-ref-']";
    static final String NEXT_PAGE = "button[data-testid='pagination-controls-next-button-visible']";
    static final String SCREEN    = "[data-sdui-screen*='EasyApply']";          // the apply popup content
    static final String SCREEN_XP = "//*[contains(@data-sdui-screen,'EasyApply')]";
    static final String BTN_CLOSE = "button[aria-label='Dismiss']";             // exact, card dismiss buttons have longer labels
    static final String EASY_APPLY_XP =
        "//*[self::button or self::a][contains(@aria-label,'Easy Apply') or normalize-space(.)='Easy Apply']"
        + "[not(ancestor::*[contains(@data-sdui-screen,'EasyApply')])]";

    public static void main(String[] args) throws Exception {
        NaukriBot.profile = Files.readString(Path.of(NaukriBot.PROFILE_FILE));

        ChromeOptions opt = new ChromeOptions();
        opt.addArguments("user-data-dir=" + System.getProperty("user.home") + "/linkedin-bot-profile");
        opt.addArguments("--start-maximized");
        WebDriver d = new ChromeDriver(opt);
        JavascriptExecutor js = (JavascriptExecutor) d;
        Scanner in = new Scanner(System.in);

        try {
            d.get("https://www.linkedin.com/feed/");
            NaukriBot.pause(3000, 5000);
            if (!d.getCurrentUrl().contains("/feed")) login(d, in);   // only if session expired

            d.get(SEARCH);
            NaukriBot.pause(4000, 6000);

            int applied = 0;
            Set<String> seen = new HashSet<>();

            for (int page = 1; page <= MAX_PAGES && applied < MAX_APPLIES; page++) {
                List<String> ids = cardIds(d);
                System.out.println("Page " + page + ": " + ids.size() + " cards");
                if (ids.isEmpty()) break;

                for (String id : ids) {
                    if (applied >= MAX_APPLIES) break;
                    if (!seen.add(id)) continue;
                    try {
                        if (processCard(d, js, id)) applied++;
                    } catch (Exception ex) {
                        System.out.println("Error on " + id + ": " + ex.getMessage());
                        closeModal(d, js);
                    }
                    NaukriBot.pause(8000, 15000);     // slow on purpose
                }

                if (applied >= MAX_APPLIES || !goNextPage(d, js, ids.get(0))) break;
            }
            System.out.println("Done. Applied: " + applied);
        } finally {
            d.quit();
        }
    }

    // ---------- list helpers ----------
    static List<String> cardIds(WebDriver d) {
        List<String> ids = new ArrayList<>();
        for (WebElement c : d.findElements(By.cssSelector(CARD))) {
            String key = c.getDomAttribute("componentkey");
            if (key != null) ids.add(key.replace("job-card-component-ref-", ""));
        }
        return ids;
    }

    static WebElement cardById(WebDriver d, String id) {
        List<WebElement> l = d.findElements(By.cssSelector("div[role='button'][componentkey='job-card-component-ref-" + id + "']"));
        return l.isEmpty() ? null : l.get(0);
    }

    static boolean goNextPage(WebDriver d, JavascriptExecutor js, String firstIdOnPage) throws Exception {
        List<WebElement> next = d.findElements(By.cssSelector(NEXT_PAGE));
        if (next.isEmpty()) { System.out.println("No more pages"); return false; }
        js.executeScript("arguments[0].scrollIntoView({block:'center'});", next.get(0));
        NaukriBot.pause(800, 1500);
        js.executeScript("arguments[0].click();", next.get(0));

        for (int i = 0; i < 15; i++) {                                // wait until the list changes
            NaukriBot.pause(900, 1200);
            List<String> ids = cardIds(d);
            if (!ids.isEmpty() && !ids.get(0).equals(firstIdOnPage)) return true;
        }
        System.out.println("Next click did not change the list");
        return false;
    }

    // ---------- one job ----------
    static boolean processCard(WebDriver d, JavascriptExecutor js, String id) throws Exception {
        WebElement card = cardById(d, id);
        if (card == null) return false;

        String title = cardTitle(card);
        String low = title.toLowerCase();

        for (String line : card.getText().split("\\R")) {             // already applied
            if (line.trim().equals("Applied")) {
                System.out.println("Skip (already applied): " + title);
                return false;
            }
        }
        boolean ok = false;
        for (String m : TITLE_MUST) if (low.contains(m)) { ok = true; break; }
        for (String s : TITLE_SKIP) if (low.contains(s)) { ok = false; break; }
        if (!ok) {
            System.out.println("Skip (title filter): " + title);
            return false;
        }

        js.executeScript("arguments[0].scrollIntoView({block:'center'});", card);
        NaukriBot.pause(500, 1000);
        js.executeScript("arguments[0].click();", card);            // opens the job in the right pane
        NaukriBot.pause(2500, 4000);

        return applyToJob(d, js, title);
    }

    // title comes from the card's dismiss button: aria-label="Dismiss <title> job"
    static String cardTitle(WebElement card) {
        try {
            String a = card.findElement(By.cssSelector("button[aria-label^='Dismiss ']")).getDomAttribute("aria-label");
            a = a.substring("Dismiss ".length());
            if (a.endsWith(" job")) a = a.substring(0, a.length() - 4);
            return a.trim();
        } catch (Exception e) {
            return "(unknown title)";
        }
    }

    // ---------- login (env vars, falls back to manual) ----------
    static void login(WebDriver d, Scanner in) throws Exception {
        String user = System.getenv("LINKEDIN_USER");
        String pass = System.getenv("LINKEDIN_PASS");

        d.get("https://www.linkedin.com/login");
        NaukriBot.pause(2000, 3500);
        if (user != null && pass != null && !d.findElements(By.id("username")).isEmpty()) {
            d.findElement(By.id("username")).sendKeys(user);
            d.findElement(By.id("password")).sendKeys(pass);
            d.findElement(By.cssSelector("button[type='submit']")).click();
            NaukriBot.pause(4000, 6000);
        }
        if (d.getCurrentUrl().contains("login") || d.getCurrentUrl().contains("checkpoint")
                || d.getCurrentUrl().contains("authwall")) {
            System.out.println("Finish the login/checkpoint in the browser, then press Enter");
            in.nextLine();
        }
    }

    // ---------- apply: Contact info > Resume > Additional questions > Review ----------
    static boolean applyToJob(WebDriver d, JavascriptExecutor js, String title) throws Exception {
        WebElement btn = null;
        for (WebElement b : d.findElements(By.xpath(EASY_APPLY_XP))) {
            if (b.isDisplayed()) { btn = b; break; }
        }
        if (btn == null) {
            System.out.println("Skip (no Easy Apply button in details pane): " + title);
            return false;
        }
        js.executeScript("arguments[0].click();", btn);

        // wait up to ~10s for the apply popup content
        boolean open = false;
        for (int i = 0; i < 10 && !open; i++) {
            NaukriBot.pause(900, 1200);
            open = !d.findElements(By.cssSelector(SCREEN)).isEmpty();
        }
        if (!open) {
            System.out.println("Skip (no apply dialog opened): " + title);
            return false;
        }

        for (int step = 0; step < 8; step++) {
            if (!fillStep(d, js)) {
                System.out.println("Skip (unanswerable question): " + title);
                closeModal(d, js);
                return false;
            }

            String before = pageLabel(d);
            WebElement b = null;
            String used = null;
            for (String label : new String[] { "Submit application", "Review", "Continue to next step", "Next" }) {
                b = stepButton(d, label);
                if (b != null) { used = label; break; }
            }
            if (b == null) {
                System.out.println("Skip (no Next/Review/Submit button found): " + title);
                closeModal(d, js);
                return false;
            }
            js.executeScript("arguments[0].click();", b);
            NaukriBot.pause(2500, 3500);

            if (used.equals("Submit application")) {
                System.out.println("Applied: " + title);
                closeModal(d, js);                                  // closes the "application sent" dialog
                return true;
            }
            // still on the same "x/5 pages" step = a required field was not filled
            if (!before.isEmpty() && before.equals(pageLabel(d))) {
                System.out.println("Skip (stuck on " + before + ", required field missing): " + title);
                closeModal(d, js);
                return false;
            }
        }
        closeModal(d, js);
        return false;
    }

    // "1/5 pages" label inside the popup
    static String pageLabel(WebDriver d) {
        for (WebElement p : d.findElements(By.xpath(SCREEN_XP + "//p[contains(.,' pages')]"))) {
            return p.getText().trim();
        }
        return "";
    }

    // buttons are searched inside the popup only, so the page's pagination "Next" is never clicked
    static WebElement stepButton(WebDriver d, String label) {
        String xp = SCREEN_XP + "//button[contains(@aria-label,'" + label + "') or normalize-space(.)='" + label + "']";
        for (WebElement b : d.findElements(By.xpath(xp))) {
            if (b.isDisplayed()) return b;
        }
        return null;
    }

    // resume page: keep the selected resume, else pick the one matching RESUME_NAME (else the first)
    static void pickResume(WebDriver d, JavascriptExecutor js) {
        List<WebElement> radios = d.findElements(By.cssSelector(SCREEN + " #easyApplyUploadedResumeRef input[type='radio']"));
        if (radios.isEmpty()) return;                          // not the resume page

        for (WebElement r : radios) {
            if (r.isSelected()) return;                        // already selected, leave it alone
        }
        WebElement pick = radios.get(0);
        for (WebElement r : radios) {
            String name = String.valueOf(r.getDomAttribute("aria-label"));
            if (name.toLowerCase().contains(RESUME_NAME.toLowerCase())) { pick = r; break; }
        }
        js.executeScript("arguments[0].click();", pick);
    }

    // fill every empty question on the current step; false = something unanswerable
    static boolean fillStep(WebDriver d, JavascriptExecutor js) throws Exception {
        pickResume(d, js);

        for (WebElement in : d.findElements(By.cssSelector(SCREEN + " input[type='text'], " + SCREEN + " input[type='number']"))) {
            if (!in.isDisplayed() || !in.getDomProperty("value").isEmpty()) continue;
            String ans = NaukriBot.askOllama(labelFor(d, in));
            if (ans == null) return false;
            in.sendKeys(ans);
        }

        for (WebElement sel : d.findElements(By.cssSelector(SCREEN + " select"))) {
            if (!sel.isDisplayed()) continue;
            Select s = new Select(sel);
            String current = s.getFirstSelectedOption().getText().trim();
            if (!current.isEmpty() && !current.toLowerCase().startsWith("select")) continue;   // already set

            List<String> options = new ArrayList<>();
            for (WebElement o : s.getOptions()) {
                String t = o.getText().trim();
                if (!t.isEmpty() && !t.toLowerCase().startsWith("select")) options.add(t);
            }
            String label = labelFor(d, sel).toLowerCase();

            if (label.contains("email") && !options.isEmpty()) {          // contact page: take the first email
                s.selectByVisibleText(options.get(0));
                continue;
            }
            if (label.contains("country code")) {                         // contact page: India (+91)
                String india = null;
                for (String o : options) if (o.contains("India")) india = o;
                if (india == null) return false;
                s.selectByVisibleText(india);
                continue;
            }
            String choice = NaukriBot.askOllamaChoice(labelFor(d, sel), options);
            if (choice == null) return false;
            s.selectByVisibleText(choice);
        }

        for (WebElement fs : d.findElements(By.cssSelector(SCREEN + " fieldset"))) {
            if (!fs.isDisplayed() || !fs.findElements(By.cssSelector("input:checked")).isEmpty()) continue;
            List<WebElement> labels = fs.findElements(By.cssSelector("label"));
            if (labels.isEmpty()) continue;
            List<String> options = new ArrayList<>();
            for (WebElement l : labels) options.add(l.getText().trim());
            String q = fs.findElements(By.cssSelector("legend")).isEmpty()
                    ? "Question" : fs.findElement(By.cssSelector("legend")).getText().trim();
            String choice = NaukriBot.askOllamaChoice(q, options);
            if (choice == null) return false;
            js.executeScript("arguments[0].click();", labels.get(options.indexOf(choice)));
        }
        return true;
    }

    static String labelFor(WebDriver d, WebElement field) {
        try {
            String id = field.getDomAttribute("id");
            if (id != null) {
                List<WebElement> l = d.findElements(By.cssSelector("label[for='" + id + "']"));
                if (!l.isEmpty()) return l.get(0).getText().trim();
            }
        } catch (Exception ignored) { }
        String aria = field.getDomAttribute("aria-label");
        return aria != null ? aria : "Question";
    }

    static void closeModal(WebDriver d, JavascriptExecutor js) {
        try {
            for (WebElement b : d.findElements(By.cssSelector(BTN_CLOSE))) {
                if (b.isDisplayed()) { js.executeScript("arguments[0].click();", b); break; }
            }
            NaukriBot.pause(1000, 1800);
            for (WebElement b : d.findElements(By.xpath("//button[.//span[normalize-space()='Discard'] or normalize-space(.)='Discard']"))) {
                if (b.isDisplayed()) { js.executeScript("arguments[0].click();", b); break; }
            }
        } catch (Exception ignored) { }
    }
}