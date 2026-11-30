package com.pulseops.common.mail;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class MailHygieneTest {

    @Test
    void subjectsNeverCarryLineBreaks() {
        assertThat(SmtpMailSender.singleLine("[PulseOps] Firing: p95\r\nBcc: victim@example.com"))
                .isEqualTo("[PulseOps] Firing: p95 Bcc: victim@example.com");
        assertThat(SmtpMailSender.singleLine("Line break\u0000here")).isEqualTo("Line break here");
        assertThat(SmtpMailSender.singleLine(null)).isEqualTo("");
    }

    @Test
    void logsShowOnlyTheStartOfAnAddress() {
        assertThat(MailDispatcher.maskEmail("jane.doe@example.com")).isEqualTo("ja***@example.com");
        assertThat(MailDispatcher.maskEmail("j@example.com")).isEqualTo("j***@example.com");
        assertThat(MailDispatcher.maskEmail("not-an-address")).isEqualTo("***");
        assertThat(MailDispatcher.maskEmail(null)).isEqualTo("unknown");
    }
}
