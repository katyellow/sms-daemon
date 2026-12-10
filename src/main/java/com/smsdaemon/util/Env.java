package com.smsdaemon.util;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

public final class Env {
    private final Map<String, String> fileValues;

    private Env(Map<String, String> fileValues) {
        this.fileValues = fileValues;
    }

    public static Env loadDefault() {
        String override = System.getenv("SMS_DAEMON_ENV_FILE");
        if (override != null && !override.isBlank()) {
            return load(Path.of(override));
        }
        Path base = Path.of(System.getProperty("user.home"), ".config", "sms-daemon");
        Path plain = base.resolve("env");
        if (Files.exists(plain)) {
            return load(plain);
        }
        return load(base.resolve(".env"));
    }

    public static Env load(Path path) {
        Map<String, String> values = new HashMap<>();
        if (Files.exists(path)) {
            try {
                for (String raw : Files.readAllLines(path)) {
                    String line = raw.trim();
                    if (line.isEmpty() || line.startsWith("#")) {
                        continue;
                    }
                    int eq = line.indexOf('=');
                    if (eq <= 0) {
                        continue;
                    }
                    String key = line.substring(0, eq).trim();
                    String value = line.substring(eq + 1).trim();
                    if ((value.startsWith("\"") && value.endsWith("\""))
                            || (value.startsWith("'") && value.endsWith("'"))) {
                        value = value.substring(1, value.length() - 1);
                    }
                    values.put(key, value);
                }
            } catch (IOException e) {
                throw new RuntimeException("Failed to read env file: " + path, e);
            }
        }
        return new Env(values);
    }

    public String get(String key) {
        String sys = System.getenv(key);
        if (sys != null && !sys.isBlank()) {
            return sys;
        }
        return fileValues.get(key);
    }

    public String get(String key, String defaultValue) {
        String v = get(key);
        return (v == null || v.isBlank()) ? defaultValue : v;
    }

    public boolean getBoolean(String key, boolean defaultValue) {
        String v = get(key);
        if (v == null || v.isBlank()) {
            return defaultValue;
        }
        return Boolean.parseBoolean(v.trim());
    }

    public int getInt(String key, int defaultValue) {
        String v = get(key);
        if (v == null || v.isBlank()) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(v.trim());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    public double getDouble(String key, double defaultValue) {
        String v = get(key);
        if (v == null || v.isBlank()) {
            return defaultValue;
        }
        try {
            return Double.parseDouble(v.trim());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    public double requireDouble(String key) {
        String v = get(key);
        if (v == null || v.isBlank()) {
            throw new IllegalStateException("Missing required config: " + key
                    + " (set env var or add to ~/.config/sms-daemon/env)");
        }
        try {
            return Double.parseDouble(v.trim());
        } catch (NumberFormatException e) {
            throw new IllegalStateException("Invalid number for " + key + ": " + v);
        }
    }

    public String require(String key) {
        String v = get(key);
        if (v == null || v.isBlank()) {
            throw new IllegalStateException("Missing required config: " + key
                    + " (set env var or add to ~/.config/sms-daemon/env)");
        }
        return v;
    }
}
