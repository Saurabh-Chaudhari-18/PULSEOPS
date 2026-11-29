package com.pulseops.alert.service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulseops.common.config.PulseOpsProperties;
import com.pulseops.common.mail.MailSenderPort;
import com.pulseops.common.mail.OutboundMail;

import org.springframework.stereotype.Component;

/**
 * Notification adapters (ADR-028): email through the existing mail port (SMTP when configured),
 * generic JSON webhooks and Slack incoming webhooks. New channel types add a case here; none of
 * them requires a paid provider.
 */
@Component
public class Notifiers {

    /** What gets delivered. {@code payload} is the webhook body; email and Slack use the text. */
    public record Message(String kind, String subject, String text, Map<String, Object> payload) {
    }

    /** A delivery that did not succeed, with a reason safe to show to the organization. */
    public static class DeliveryException extends Exception {
        public DeliveryException(String message) {
            super(message);
        }
    }

    private final MailSenderPort mail;
    private final ObjectMapper objectMapper;
    private final PulseOpsProperties.Alerts settings;
    private final HttpClient http;

    public Notifiers(MailSenderPort mail, ObjectMapper objectMapper, PulseOpsProperties props) {
        this.mail = mail;
        this.objectMapper = objectMapper;
        this.settings = props.alerts();
        this.http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(settings.webhookTimeout())
                .followRedirects(HttpClient.Redirect.NEVER) // a redirect could point at an internal address
                .build();
    }

    public void send(String type, String target, Message message) throws DeliveryException {
        switch (type) {
            case "email" -> email(target, message);
            case "webhook" -> post(target, json(message.payload()), message.kind());
            case "slack" -> post(target, json(Map.of("text", message.subject() + "\n" + message.text())), message.kind());
            default -> throw new DeliveryException("Unknown channel type " + type);
        }
    }

    private void email(String to, Message message) throws DeliveryException {
        try {
            mail.send(new OutboundMail(to, message.subject(), message.text()));
        } catch (RuntimeException e) {
            throw new DeliveryException("Email could not be sent: " + safe(e.getMessage()));
        }
    }

    private void post(String url, String body, String kind) throws DeliveryException {
        URI uri;
        try {
            uri = WebhookTargets.validateUrl(url, settings.allowHttpWebhooks());
            WebhookTargets.checkResolvable(uri, settings.allowPrivateWebhookTargets());
        } catch (RuntimeException e) {
            throw new DeliveryException(safe(e.getMessage()));
        }
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(settings.webhookTimeout())
                .header("Content-Type", "application/json")
                .header("User-Agent", "PulseOps-Alerts/1.0")
                .header("X-PulseOps-Event", "alert." + kind)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        try {
            HttpResponse<Void> response = http.send(request, HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new DeliveryException("The endpoint answered HTTP " + response.statusCode());
            }
        } catch (IOException e) {
            throw new DeliveryException("The endpoint could not be reached: " + safe(e.getClass().getSimpleName()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DeliveryException("Delivery was interrupted");
        }
    }

    private String json(Object value) throws DeliveryException {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new DeliveryException("The notification could not be encoded");
        }
    }

    static String safe(String message) {
        if (message == null) {
            return "unknown error";
        }
        return message.length() > 300 ? message.substring(0, 300) : message;
    }
}
