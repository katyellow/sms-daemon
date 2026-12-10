package com.smsdaemon;

import com.smsdaemon.sender.SmsSender;
import com.smsdaemon.sender.TwilioSmsSender;
import com.smsdaemon.util.Env;
import com.smsdaemon.weather.WeatherCondition;
import com.smsdaemon.weather.WeatherCondition.WeatherEvaluation;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.FileHandler;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

public final class Main {
    private static final Logger LOG = Logger.getLogger("sms-daemon");

    public static void main(String[] args) throws Exception {
        Env env = Env.loadDefault();
        configureLogging(env);

        /* Twilio SMS configurations */
        String to = env.require("SMS_TO");
        boolean dryRun = env.getBoolean("DRY_RUN", true);
        boolean rawBody = env.getBoolean("SMS_RAW_BODY", true);
        int intervalMinutes = Math.max(1, env.getInt("SEND_INTERVAL_MINUTES", 60));

        /* Weather Conditions */
        double latitude = env.requireDouble("WEATHER_LAT");
        double longitude = env.requireDouble("WEATHER_LON");
        // unit: degrees celsius
        double minTemp = env.getDouble("WEATHER_MIN_TEMP", 14.0);
        // unit: degrees celsius
        double maxTemp = env.getDouble("WEATHER_MAX_TEMP", 25.0);
        double maxDewPoint = env.getDouble("WEATHER_MAX_DEW_POINT", 15.0);
        // unit: millimeters
        double maxPrecipitation = env.getDouble("WEATHER_MAX_PRECIPITATION", 0.0);
        // unit: percent
        double maxPOP = env.getDouble("WEATHER_MAX_POP", 20.0);

        SmsSender sender = buildSender(env, dryRun);
        WeatherCondition condition = new WeatherCondition(latitude, longitude, minTemp, maxTemp, maxDewPoint, maxPrecipitation, maxPOP);
        AtomicBoolean windowsOpen = new AtomicBoolean(false);

        LOG.info("Starting sms-daemon. sender=" + sender.name()
                + " intervalMinutes=" + intervalMinutes
                + " to=" + SmsSender.maskPhone(to)
                + " dryRun=" + dryRun
                + " rawBody=" + rawBody
                + " lat=" + latitude
                + " lon=" + longitude
                + " windowsOpen=" + windowsOpen.get()
                + " temp=[" + minTemp + ".." + maxTemp + "]"
                + " maxDewPoint=" + maxDewPoint
                + " maxPrecipitation=" + maxPrecipitation
                + " maxPOP=" + maxPOP);

        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "sms-daemon-scheduler");
            t.setDaemon(false);
            return t;
        });

        Runnable task = () -> {
            WeatherEvaluation eval = condition.evaluate();
            if (!eval.known()) {
                LOG.info("Weather unknown; holding state (windowsOpen=" + windowsOpen.get() + "), no send.");
                return;
            }
            boolean met = eval.met();
            boolean current = windowsOpen.get();
            if (met == current) {
                LOG.info("No state change (windowsOpen=" + current + "); skipping send.");
                return;
            }
            String body = buildMessage(rawBody, met, eval);
            LOG.info("State change " + current + " -> " + met + "; sending " + (met ? "OPEN" : "CLOSE") + " message.");
            if (sendWithRetry(sender, to, body, 3)) {
                windowsOpen.set(met);
                LOG.info("windowsOpen is now " + windowsOpen.get());
            } else {
                LOG.warning("Send failed; windowsOpen remains " + windowsOpen.get() + " (will retry on next tick).");
            }
        };

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            LOG.info("Shutdown requested, stopping scheduler...");
            scheduler.shutdown();
            try {
                if (!scheduler.awaitTermination(10, TimeUnit.SECONDS)) {
                    scheduler.shutdownNow();
                }
            } catch (InterruptedException e) {
                scheduler.shutdownNow();
                Thread.currentThread().interrupt();
            }
            LOG.info("sms-daemon stopped.");
        }, "sms-daemon-shutdown"));

        scheduler.scheduleAtFixedRate(task, 0, intervalMinutes, TimeUnit.MINUTES);
        try {
            scheduler.awaitTermination(Long.MAX_VALUE, TimeUnit.DAYS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String buildMessage(boolean rawBody, boolean met, WeatherEvaluation eval) {
        if (rawBody) {  // rawBody is true when Twilio is in free Trial mode
            return "sms_2fa";
        }
        if (met) {
            return WeatherCondition.openMessage(eval.reading());
        }
        return WeatherCondition.closeMessage(eval.failures());
    }

    private static SmsSender buildSender(Env env, boolean dryRun) {
        if (dryRun) {
            return SmsSender.console();
        }
        String sid = env.require("TWILIO_ACCOUNT_SID");
        String token = env.require("TWILIO_AUTH_TOKEN");
        String from = env.require("TWILIO_FROM");
        if (sid.startsWith("ACxxx") || token.contains("your_auth_token")) {
            throw new IllegalStateException("Twilio credentials look like placeholders. Update ~/.config/sms-daemon/env");
        }
        return new TwilioSmsSender(sid, token, from);
    }

    private static boolean sendWithRetry(SmsSender sender, String to, String body, int maxAttempts) {
        long backoffMs = 2000L;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                LOG.info("Send attempt " + attempt + "/" + maxAttempts + " via " + sender.name());
                sender.send(to, body);
                LOG.info("Send succeeded at " + Instant.now());
                return true;
            } catch (Exception e) {
                LOG.log(Level.WARNING, "Send attempt " + attempt + " failed: " + e.getMessage(), e);
                if (attempt == maxAttempts) {
                    LOG.severe("Giving up after " + maxAttempts + " attempts.");
                    return false;
                }
                try {
                    Thread.sleep(backoffMs);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return false;
                }
                backoffMs = Math.min(backoffMs * 2, 30000L);
            }
        }
        return false;
    }

    private static void configureLogging(Env env) throws IOException {
        String logDirStr = env.get("SMS_DAEMON_LOG_DIR",
                Path.of(System.getProperty("user.home"), "Library", "Logs", "sms-daemon").toString());
        Path logDir = Path.of(logDirStr);
        Files.createDirectories(logDir);
        Path logFile = logDir.resolve("daemon.log");

        Logger root = Logger.getLogger("");
        for (Handler h : root.getHandlers()) {
            h.setLevel(Level.INFO);
        }

        FileHandler fh = new FileHandler(logFile.toString(), 1024 * 1024, 3, true);
        fh.setFormatter(new SimpleFormatter());
        fh.setLevel(Level.INFO);
        LOG.addHandler(fh);
        LOG.setLevel(Level.INFO);
        LOG.info("Logging to " + logFile);
    }
}
