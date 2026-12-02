# Your account

Registering, signing in, your profile, your password and your sessions.

## Register

Select **Create an account** on the sign-in page and enter your **Full name**, **Work email** and a **Password**.

Password rules:

- at least **12 characters** and at most 72 bytes (longer passwords are rejected, never silently cut);
- not a common password, not your email address, and not trivially repetitive (`aaaaaaaaaaaa`).

A long passphrase such as `correct horse battery staple` is both easy to remember and strong.

If the server requires email verification (the default for team installations), you receive a link. Open it to activate your account, then sign in. Links last 24 hours; if yours expired, request a new one from the sign-in page.

## Sign in and stay signed in

- After you sign in, the app keeps you signed in for up to **14 days** of inactivity on that browser, renewing your session quietly in the background.
- Your session lives in a secure cookie that scripts cannot read, plus a short-lived token kept only in memory, never in browser storage.
- Signing out in one tab signs out every PulseOps tab in that browser.
- Too many failed attempts on an account or from one address are slowed down for a few minutes.

## Forgot your password

Select **Forgot your password?** on the sign-in page and enter your email. If an account exists, a reset link is sent (the page says the same whether or not it exists, so nobody can use it to find accounts). The link lasts **30 minutes** and works once. Resetting your password **signs you out everywhere**.

> [!NOTE]
> Reset needs the server to send email. On installations without email, ask an owner or your operator for help.

## Account settings

Open the account menu (your initials, top right) → **Account settings**.

| Panel | What you can do |
|---|---|
| **Profile** | Change your **Full name** and select **Save name**. Your email cannot be changed |
| **Password** | Enter your **Current password** and a **New password**, then **Change password**. This signs you out everywhere, including here. Limited to 5 attempts per 15 minutes |
| **Sessions** | **Sign out everywhere** ends every session on every device, for example after using a shared computer or losing a laptop |

## Security notes

- PulseOps never emails your password and never asks for it outside the sign-in and password pages.
- Reset and verification links carry their secret after the `#` in the address, which browsers never send to any server, so it cannot end up in server logs.
- If you suspect someone else used your account, change your password (which ends all sessions) and tell an owner, who can check the [audit log](audit-log.md).

## Related

- [Team and roles](team-and-roles.md)
- [API reference: authentication](../reference/api-auth.md)
