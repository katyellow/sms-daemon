package com.smsdaemon.sender;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.logging.Logger;

public class TwilioSmsSender implements SmsSender {
    private static final Logger LOG = Logger.getLogger(TwilioSmsSender.class.getName());
    private static final String API_BASE = "https://api.twilio.com/2010-04-01/Accounts/";

    private final String accountSid;
    private final String authToken;
    private final String from;
    private final HttpClient http;

    public TwilioSmsSender(String accountSid, String authToken, String from) {
        this.accountSid = accountSid;
        this.authToken = authToken;
        this.from = from;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .build();
    }

    @Override
    public void send(String to, String body) throws Exception {
        String form = "To=" + enc(to) + "&From=" + enc(from) + "&Body=" + enc(body);
        String url = API_BASE + encPath(accountSid) + "/Messages.json";
        String basic = Base64.getEncoder().encodeToString((accountSid + ":" + authToken).getBytes(StandardCharsets.UTF_8));

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(30))
                .header("Authorization", "Basic " + basic)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();

        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        int status = response.statusCode();
        if (status >= 200 && status < 300) {
            LOG.info("Twilio accepted message (status " + status + ") to " + SmsSender.maskPhone(to));
            return;
        }
        String bodySnippet = response.body();
        if (bodySnippet != null && bodySnippet.length() > 500) {
            bodySnippet = bodySnippet.substring(0, 500) + "...";
        }
        throw new IOException("Twilio send failed: HTTP " + status + " body=" + bodySnippet);
    }

    @Override
    public String name() {
        return "twilio";
    }

    private static String enc(String v) {
        return URLEncoder.encode(v, StandardCharsets.UTF_8);
    }

    private static String encPath(String v) {
        return URLEncoder.encode(v, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
