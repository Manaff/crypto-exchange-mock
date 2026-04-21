package exchange.reporting;

import com.aventstack.extentreports.ExtentReports;
import com.aventstack.extentreports.ExtentTest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.testng.*;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

public class ExtentTestNGListener implements IInvokedMethodListener, ITestListener, ISuiteListener {

    private static final Logger log = LoggerFactory.getLogger(ExtentTestNGListener.class);
    private static final ThreadLocal<ExtentTest> CURRENT = new ThreadLocal<>();

    private ExtentReports extent;
    private final AtomicInteger passed  = new AtomicInteger();
    private final AtomicInteger failed  = new AtomicInteger();
    private final AtomicInteger skipped = new AtomicInteger();

    @Override
    public void onStart(ISuite suite) {
        extent = ExtentManager.getInstance();
        log.info("Test suite started: " + suite.getName());
    }

    @Override
    public void onFinish(ISuite suite) {
        if (extent != null) {
            try {
                extent.flush();
            } catch (Throwable t) {
                log.warn("Extent flush failed on suite end: " + t);
            }
        }
        int p = passed.get(), f = failed.get(), s = skipped.get();
        log.info(String.format("Suite finished — Passed: %d | Failed: %d | Skipped: %d", p, f, s));
    }

    @Override
    public void beforeInvocation(IInvokedMethod method, ITestResult result) {
        if (!method.isTestMethod()) return;
        String name = resolveDisplayName(result);
        result.setAttribute("displayName", name);
        ExtentTest test = extent.createTest(name)
                                .assignCategory(result.getTestClass().getName());
        CURRENT.set(test);
    }

    @Override public void onTestStart(ITestResult result) {}
    @Override public void onTestSuccess(ITestResult r) { mark(t -> t.pass("Passed")); passed.incrementAndGet(); }
    @Override public void onTestFailure(ITestResult r) { mark(t -> t.fail(r.getThrowable())); failed.incrementAndGet(); }
    @Override public void onTestSkipped(ITestResult r) {
        mark(t -> { if (r.getThrowable() != null) t.skip(r.getThrowable()); else t.skip("Skipped"); });
        skipped.incrementAndGet();
    }
    @Override public void onTestFailedButWithinSuccessPercentage(ITestResult r) {}
    @Override public void onTestFailedWithTimeout(ITestResult r) { onTestFailure(r); }
    @Override public void onStart(ITestContext ctx) {}
    @Override public void onFinish(ITestContext ctx) {}

    public static ExtentTest currentTest() { return CURRENT.get(); }
    public static void clearCurrentTest() { CURRENT.remove(); }

    private void mark(java.util.function.Consumer<ExtentTest> action) {
        ExtentTest t = CURRENT.get();
        if (t != null) action.accept(t);
    }

    private static String resolveDisplayName(ITestResult r) {
        Object[] params = r.getParameters();
        if (params != null && params.length > 0 && params[0] instanceof String s && !s.isBlank()) return withUid(s);
        Object inst = r.getInstance();
        if (inst instanceof ITest it) { String n = it.getTestName(); if (n != null && !n.isBlank()) return withUid(n); }
        return withUid(r.getMethod().getMethodName());
    }

    private static String withUid(String base) {
        return base + " [" + UUID.randomUUID().toString().substring(0, 8) + "]";
    }
}
