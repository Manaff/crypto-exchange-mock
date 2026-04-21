package exchange.reporting;

import com.aventstack.extentreports.ExtentReports;
import com.aventstack.extentreports.ExtentTest;
import com.aventstack.extentreports.reporter.ExtentSparkReporter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.testng.ITest;
import org.testng.ITestResult;

import java.io.File;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

public final class ExtentManager {

    private static final Logger log = LoggerFactory.getLogger(ExtentManager.class);
    private static final InheritableThreadLocal<ExtentTest> TEST = new InheritableThreadLocal<>();
    private static volatile ExtentReports EXTENT;
    private static volatile String reportPath;

    private ExtentManager() {}

    public static ExtentReports getInstance() {
        if (EXTENT == null) {
            synchronized (ExtentManager.class) {
                if (EXTENT == null) {
                    EXTENT = createInstance();
                }
            }
        }
        return EXTENT;
    }

    public static void clear() { TEST.remove(); }

    public static void flush() {
        try {
            getInstance().flush();
        } catch (Throwable t) {
            log.warn("Extent flush failed: {}", t.toString());
        }
    }

    public static String getReportPath() {
        getInstance();
        return reportPath;
    }

    static String computeDisplayName(ITestResult r) {
        Object dn = r.getAttribute("displayName");
        if (dn instanceof String s && !s.isBlank()) return s;

        Object inst = r.getInstance();
        if (inst instanceof ITest it) {
            String n = it.getTestName();
            if (n != null && !n.isBlank()) return n;
        }

        Object[] params = r.getParameters();
        if (params != null && params.length > 0 && params[0] instanceof String s && !s.isBlank()) return s;

        return r.getMethod().getMethodName();
    }

    private static ExtentReports createInstance() {
        String dir = System.getProperty("extent.dir", "target/extent");
        new File(dir).mkdirs();

        String ts = LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd-MM-yyyy_HH-mm-ss"));
        reportPath = dir + "/TestRunReport_" + ts + ".html";

        ExtentSparkReporter spark = new ExtentSparkReporter(reportPath);
        spark.config().setDocumentTitle("Exchange Mock - Test Report");
        spark.config().setReportName("Integration Test Run " + ts);
        spark.config().setTimeStampFormat("yyyy-MM-dd HH:mm:ss");

        ExtentReports er = new ExtentReports();
        er.attachReporter(spark);
        er.setSystemInfo("Run Started", ts);
        er.setSystemInfo("Java", System.getProperty("java.version", "n/a"));
        er.setSystemInfo("OS", System.getProperty("os.name", "n/a"));

        return er;
    }
}
