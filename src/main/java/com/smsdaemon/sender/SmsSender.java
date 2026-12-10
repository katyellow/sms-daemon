package com.smsdaemon.sender;

import java.util.logging.Logger;

public interface SmsSender {
    void send(String to, String body) throws Exception;
    String name();

    static String maskPhone(String phone) {
        if (phone == null || phone.length() < 4) return "***";
        return "***" + phone.substring(phone.length() - 4);
    }

    static SmsSender console() {
        return new SmsSender() {
            private final Logger LOG = Logger.getLogger("com.smsdaemon.sender.ConsoleSmsSender");

            @Override
            public void send(String to, String body) {
                LOG.info("[DRY_RUN] would send SMS to " + SmsSender.maskPhone(to) + ": " + body);
            }

            @Override
            public String name() {
                return "console-dry-run";
            }
        };
    }
}
