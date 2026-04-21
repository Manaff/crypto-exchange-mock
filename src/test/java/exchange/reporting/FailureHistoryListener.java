package exchange.reporting;

import com.aventstack.extentreports.ExtentTest;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.testng.ITestListener;
import org.testng.ITestResult;

import java.io.File;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

public class FailureHistoryListener implements ITestListener {

    private static final Logger log = LoggerFactory.getLogger(FailureHistoryListener.class);
    private static final String HISTORY_FILE = ".failure-history.json";
    private static final ObjectMapper mapper = new ObjectMapper();
    private Map<String, Map<String, Object>> history;

    @Override
    public void onTestStart(ITestResult result) {
        if (history == null) history = load();
    }

    @Override
    public void onTestSuccess(ITestResult result) {
        String name = testName(result);
        Map<String, Object> entry = history.get(name);

        // Log recovery in report if it previously failed
        if (entry != null) {
            int retries = (int) entry.get("retries");
            ExtentTest ext = ExtentTestNGListener.currentTest();
            if (ext != null) {
                ext.info("Passed after " + retries + " previous failure(s)");
            }
        }

        history.remove(name);
        save();
    }

    @Override
    public void onTestFailure(ITestResult result) {
        String name = testName(result);
        Map<String, Object> entry = history.getOrDefault(name, new LinkedHashMap<>());
        int retries = entry.containsKey("retries") ? (int) entry.get("retries") + 1 : 1;
        entry.put("retries", retries);
        entry.put("lastFailed", LocalDate.now().toString());
        history.put(name, entry);
        save();

        // Log retry count in report
        ExtentTest ext = ExtentTestNGListener.currentTest();
        if (ext != null) {
            ext.warning("Failure #" + retries + " | Last failed: " + entry.get("lastFailed"));
        }
    }

    private String testName(ITestResult r) {
        Object[] params = r.getParameters();
        if (params != null && params.length > 0 && params[0] instanceof String s && !s.isBlank()) {
            return r.getMethod().getMethodName() + " | " + s;
        }
        return r.getMethod().getMethodName();
    }

    private Map<String, Map<String, Object>> load() {
        try {
            File f = new File(HISTORY_FILE);
            if (f.exists()) return mapper.readValue(f, new TypeReference<>() {});
        } catch (Exception e) {
            log.warn("Could not load failure history from " + HISTORY_FILE + " — starting fresh: " + e);
        }
        return new LinkedHashMap<>();
    }

    private void save() {
        try {
            mapper.writerWithDefaultPrettyPrinter().writeValue(new File(HISTORY_FILE), history);
        } catch (Exception e) {
            log.warn("Could not save failure history to " + HISTORY_FILE + ": " + e);
        }
    }
}
