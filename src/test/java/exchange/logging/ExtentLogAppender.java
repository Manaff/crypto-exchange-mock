package exchange.logging;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import com.aventstack.extentreports.ExtentTest;
import exchange.reporting.ExtentTestNGListener;

public class ExtentLogAppender extends AppenderBase<ILoggingEvent> {

    private static final String APP_LOGGER_PREFIX = "exchange.";

    @Override
    protected void append(ILoggingEvent event) {
        try {
            if (!event.getLoggerName().startsWith(APP_LOGGER_PREFIX)) return;
            ExtentTest currentTest = ExtentTestNGListener.currentTest();
            if (currentTest == null) return;

            String message = event.getFormattedMessage();
            switch (event.getLevel().levelInt) {
                case Level.ERROR_INT -> currentTest.fail(message);
                case Level.WARN_INT  -> currentTest.warning(message);
                default              -> currentTest.info(message);
            }
        } catch (Exception e) {
            System.err.println("Error in ExtentLogAppender: " + e.getMessage());
        }
    }
}
