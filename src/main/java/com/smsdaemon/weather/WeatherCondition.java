package com.smsdaemon.weather;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

public class WeatherCondition {
    private static final Logger LOG = Logger.getLogger(WeatherCondition.class.getName());
    private static final String BASE = "https://api.open-meteo.com/v1/forecast";

    private final double latitude;
    private final double longitude;
    private final double minTemp;
    private final double maxTemp;
    private final double maxDewPoint;
    private final double maxPrecipitation;
    private final double maxPOP;
    private final HttpClient http;

    public WeatherCondition(double latitude, double longitude, double minTemp, double maxTemp,
                            double maxDewPoint, double maxPrecipitation, double maxPOP) {
        this.latitude = latitude;
        this.longitude = longitude;
        this.minTemp = minTemp;
        this.maxTemp = maxTemp;
        this.maxDewPoint = maxDewPoint;
        this.maxPrecipitation = maxPrecipitation;
        this.maxPOP = maxPOP;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }

    public WeatherEvaluation evaluate() {
        try {
            WeatherReading r = fetchCurrent();
            List<String> failures = new ArrayList<>();
            if (r.temperatureC() < minTemp || r.temperatureC() > maxTemp) {
                failures.add("temp " + fmt(r.temperatureC()) + "C (outside " + fmt(minTemp) + "-" + fmt(maxTemp) + "C)");
            }
            if (r.dewPointC() >= maxDewPoint) {
                failures.add("dew point " + fmt(r.dewPointC()) + "C (>= " + fmt(maxDewPoint) + "C)");
            }
            if (r.precipitationMm() > maxPrecipitation) {
                failures.add("precip " + fmt(r.precipitationMm()) + "mm (> " + fmt(maxPrecipitation) + "mm)");
            }
            if (r.precipitationProbabilityPct() >= maxPOP) {
                failures.add("POP " + fmt(r.precipitationProbabilityPct()) + "% (>= " + fmt(maxPOP) + "%)");
            }
            boolean met = failures.isEmpty();
            LOG.info("Weather check lat=" + latitude + " lon=" + longitude + " " + r
                    + " => " + (met ? "PASS" : "NOT MET" + (failures.isEmpty() ? "" : " [" + String.join("; ", failures) + "]")));
            return new WeatherEvaluation(true, met, r, failures);
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Weather check failed; holding state (no send): " + e.getMessage(), e);
            return WeatherEvaluation.unknown();
        }
    }

    public static String openMessage(WeatherReading r) {
        return "Open your windows, it's beautiful outside. Temp " + fmt(r.temperatureC()) + "C, dew point " + fmt(r.dewPointC())
                + "C, precip " + fmt(r.precipitationMm()) + "mm, POP " + fmt(r.precipitationProbabilityPct()) + "%.";
    }

    public static String closeMessage(List<String> failures) {
        String reason = failures.isEmpty() ? "conditions no longer met" : String.join("; ", failures);
        return "Close your windows - " + reason + ".";
    }

    private WeatherReading fetchCurrent() throws IOException, InterruptedException {
        String url = BASE
                + "?latitude=" + latitude
                + "&longitude=" + longitude
                + "&current=temperature_2m,dew_point_2m,precipitation"
                + "&hourly=precipitation_probability"
                + "&forecast_hours=1"
                + "&timezone=auto";

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(20))
                .header("Accept", "application/json")
                .GET()
                .build();

        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("Open-Meteo HTTP " + response.statusCode() + ": " + snippet(response.body()));
        }
        return parse(response.body());
    }

    static WeatherReading parse(String json) {
        String current = extractObject(json, "current");
        if (current == null) {
            throw new IllegalArgumentException("Missing 'current' in weather response");
        }
        double temp = extractNumber(current, "temperature_2m");
        double dew = extractNumber(current, "dew_point_2m");
        double precip = extractNumber(current, "precipitation");

        String hourly = extractObject(json, "hourly");
        if (hourly == null) {
            throw new IllegalArgumentException("Missing 'hourly' in weather response");
        }
        double precipProb = extractFirstArrayNumber(hourly, "precipitation_probability");
        return new WeatherReading(temp, dew, precip, precipProb);
    }

    private static String extractObject(String json, String key) {
        String needle = "\"" + key + "\"";
        int keyIdx = json.indexOf(needle);
        if (keyIdx < 0) {
            return null;
        }
        int brace = json.indexOf('{', keyIdx + needle.length());
        if (brace < 0) {
            return null;
        }
        int depth = 0;
        boolean inString = false;
        for (int i = brace; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '"' && (i == 0 || json.charAt(i - 1) != '\\')) {
                inString = !inString;
            }
            if (inString) {
                continue;
            }
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return json.substring(brace, i + 1);
                }
            }
        }
        return null;
    }

    private static double extractNumber(String json, String key) {
        int keyIdx = indexOfKey(json, key);
        int colon = json.indexOf(':', keyIdx + key.length() + 2);
        if (colon < 0) {
            throw new IllegalArgumentException("Malformed '" + key + "' in weather response");
        }
        return parseNumberAt(json, colon + 1, "Missing numeric value for '" + key + "'");
    }

    private static double extractFirstArrayNumber(String json, String key) {
        int keyIdx = indexOfKey(json, key);
        int bracket = json.indexOf('[', keyIdx + key.length() + 2);
        if (bracket < 0) {
            throw new IllegalArgumentException("Malformed array for '" + key + "'");
        }
        return parseNumberAt(json, bracket + 1, "Missing numeric value in array '" + key + "'");
    }

    private static int indexOfKey(String json, String key) {
        int keyIdx = json.indexOf("\"" + key + "\"");
        if (keyIdx < 0) {
            throw new IllegalArgumentException("Missing '" + key + "' in weather response");
        }
        return keyIdx;
    }

    private static double parseNumberAt(String json, int i, String missingMessage) {
        while (i < json.length() && Character.isWhitespace(json.charAt(i))) {
            i++;
        }
        int start = i;
        if (i < json.length() && (json.charAt(i) == '-' || json.charAt(i) == '+')) {
            i++;
        }
        while (i < json.length()) {
            char c = json.charAt(i);
            if ((c >= '0' && c <= '9') || c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-') {
                i++;
            } else {
                break;
            }
        }
        if (start == i) {
            throw new IllegalArgumentException(missingMessage);
        }
        return Double.parseDouble(json.substring(start, i));
    }

    private static String snippet(String body) {
        if (body == null) return "";
        return body.length() > 300 ? body.substring(0, 300) + "..." : body;
    }

    private static String fmt(double v) {
        if (v == Math.rint(v)) {
            return String.valueOf((long) v);
        }
        return String.format(java.util.Locale.US, "%.1f", v);
    }

    public record WeatherReading(double temperatureC, double dewPointC, double precipitationMm,
                                 double precipitationProbabilityPct) {
        @Override
        public String toString() {
            return "tempC=" + fmt(temperatureC)
                    + ", dewPointC=" + fmt(dewPointC)
                    + ", precipMm=" + fmt(precipitationMm)
                    + ", precipProbPct=" + fmt(precipitationProbabilityPct);
        }
    }

    public record WeatherEvaluation(boolean known, boolean met, WeatherReading reading, List<String> failures) {
        public static WeatherEvaluation unknown() {
            return new WeatherEvaluation(false, false, null, Collections.emptyList());
        }
    }
}
