package com.automation.main;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.openqa.selenium.By;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.support.ui.WebDriverWait;

public class NaukriResumeUpdater {

    static final String PROFILE_URL = "https://www.naukri.com/mnjuser/profile";
    // Naukri's hidden file input on the profile page (verify in DevTools if it fails)
    static final String RESUME_INPUT = "input#attachCV, input[type='file']";

    static void log(String msg) {
        System.out.println("[ResumeUpdater] " + msg);
    }

    // standalone run
    public static void main(String[] args) throws Exception {
        run();
    }

    // called by NaukriRunner
    public static void run() throws Exception {
        String user = System.getenv("NAUKRI_USER");
        String pass = System.getenv("NAUKRI_PASS");
        String resume = System.getenv("RESUME_PATH");     // full path of the (renamed) resume file
        if (user == null || pass == null) throw new RuntimeException("Set NAUKRI_USER and NAUKRI_PASS env vars");
        if (resume == null || !Files.exists(Path.of(resume))) throw new RuntimeException("RESUME_PATH missing or file not found: " + resume);

        log("Resume file: " + resume + " (" + Files.size(Path.of(resume)) / 1024 + " KB)");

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

        try {
            log("Logging in");
            NaukriBot.login(d, wait, user, pass);

            log("Opening profile page");
            d.get(PROFILE_URL);
            NaukriBot.pause(5000, 7000);

            List<WebElement> inputs = d.findElements(By.cssSelector(RESUME_INPUT));
            if (inputs.isEmpty()) {
                NaukriBot.shot(d, "resume_no_input");
                throw new RuntimeException("Resume upload input not found on profile page (see resume_no_input.png)");
            }
            log("Uploading resume");
            inputs.get(0).sendKeys(Path.of(resume).toAbsolutePath().toString());
            NaukriBot.pause(7000, 10000);                     // let the upload finish

            String page = d.getPageSource().toLowerCase();
            NaukriBot.shot(d, "resume_after_upload");
            if (page.contains("successfully uploaded") || page.contains("resume has been successfully")) {
                log("Resume uploaded: " + Path.of(resume).getFileName());
            } else {
                log("Upload sent, but no success message seen. Check resume_after_upload.png");
            }
        } finally {
            d.quit();
            log("Browser closed");
        }
    }
}