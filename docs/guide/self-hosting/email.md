# Email

PulseOps sends email for four things:

| Email | When |
|---|---|
| Verify your email | After registering, when verification is on |
| Reset your password | After **Forgot your password?** |
| Account notice | When someone tries to register with an address that already has an account |
| Alerts | When an alert rule with an **Email** channel fires or recovers, and for **Send test** |

## Configure SMTP

Any SMTP server works: your company's mail server, Microsoft 365, Google Workspace, or a sending service such as Amazon SES, Mailgun, Postmark or Brevo (several have free tiers).

**Docker Compose.** Copy the example and fill it in:

```bash
cd deployment
cp smtp.env.example smtp.env
```

```bash
SPRING_MAIL_HOST=smtp.example.com
SPRING_MAIL_PORT=587
SPRING_MAIL_USERNAME=pulseops@example.com
SPRING_MAIL_PASSWORD=your-smtp-password
SPRING_MAIL_PROPERTIES_MAIL_SMTP_AUTH=true
SPRING_MAIL_PROPERTIES_MAIL_SMTP_STARTTLS_ENABLE=true
```

Set the sender in `.env`, using an address your SMTP server is allowed to send from:

```bash
PULSEOPS_MAIL_FROM=pulseops@example.com
```

Then `docker compose up -d`. `smtp.env` is only read when it exists, and it is in `.gitignore`.

**Running the backend directly.** Set the same `SPRING_MAIL_*` variables in its environment.

> [!NOTE]
> Leave the `SPRING_MAIL_*` variables out entirely when you have no mail server. Even an empty `SPRING_MAIL_HOST` switches mail on.

## Without a mail server

| Setting | Behaviour |
|---|---|
| Verification on (default) and no SMTP | The backend **refuses to start** and says why. This is deliberate: otherwise nobody could ever verify their account. |
| `PULSEOPS_REQUIRE_EMAIL_VERIFICATION=false` and no SMTP | Accounts work without verification. Password-reset and alert emails can't be delivered; alert history records the failure. Use Slack or webhook channels for alerts. |
| `dev` profile | Emails are written to the backend's log (look for `DEV MAIL`) instead of sent. For local development only. |

## Security

- The mail server's certificate host name is checked, and connections time out after 10 seconds, so a slow mail server can't stall PulseOps.
- Links in emails use `PULSEOPS_PUBLIC_URL`; set it to the address people really use.
- Password-reset links carry their token after `#` in the URL, which browsers never send to servers, so it doesn't end up in proxy logs. Links work once and expire after 30 minutes.
- Email subjects are forced onto one line and names can't contain control characters, so alert and incident names can't inject mail headers.

## Troubleshooting

| Symptom | Check |
|---|---|
| Backend won't start: *Email verification is required … but no SMTP server is configured* | Create `smtp.env`, or set `PULSEOPS_REQUIRE_EMAIL_VERIFICATION=false` |
| **Send test** on an email channel fails | The error shown names the problem: authentication, connection refused, a rejected sender. Check `docker compose logs backend`. |
| Emails arrive in spam | Send from a domain with SPF and DKIM records for your SMTP provider |
| Links in emails point to `localhost` | Set `PULSEOPS_PUBLIC_URL` |
