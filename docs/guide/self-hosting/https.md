# HTTPS and remote access

Out of the box PulseOps listens only on `127.0.0.1:8088`: this machine can reach it, nothing else can. To let colleagues and applications on other machines in, put a TLS-terminating proxy in front of it.

## Why HTTPS is required

- **Sign-in.** The session cookie is marked *Secure*. Browsers keep it on `https://` sites and on `http://localhost`, nowhere else. Over plain HTTP from another machine, people can sign in but are signed out again at once.
- **Secrets on the wire.** Passwords and integration keys must never cross a network unencrypted.

Don't work around this by setting `PULSEOPS_COOKIE_SECURE=false` on a shared installation; serve HTTPS instead.

## With Caddy (simplest)

[Caddy](https://caddyserver.com/) is a free web server that gets and renews certificates automatically. On the same machine as PulseOps, with a DNS name pointing at it:

```text
pulseops.example.com {
    reverse_proxy 127.0.0.1:8088
}
```

Then, in `deployment/.env`:

```bash
PULSEOPS_PUBLIC_URL=https://pulseops.example.com
PULSEOPS_INGEST_PUBLIC_URL=https://pulseops.example.com
```

and apply it:

```bash
docker compose up -d
```

`PULSEOPS_PUBLIC_URL` is used in email links, alert links and as the allowed web origin; `PULSEOPS_INGEST_PUBLIC_URL` is what the connection guides tell applications to use.

## With nginx

```nginx
server {
    listen 443 ssl;
    server_name pulseops.example.com;
    ssl_certificate     /etc/letsencrypt/live/pulseops.example.com/fullchain.pem;
    ssl_certificate_key /etc/letsencrypt/live/pulseops.example.com/privkey.pem;

    client_max_body_size 4m;

    location / {
        proxy_pass http://127.0.0.1:8088;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-For $remote_addr;
        proxy_set_header X-Forwarded-Proto https;
    }
}
```

## When the proxy runs on another machine

The web container must then listen on an interface the proxy can reach, and trust the proxy's forwarded client address:

```bash
PULSEOPS_BIND_ADDRESS=10.0.0.5        # this machine's address on the private network
PULSEOPS_TRUSTED_PROXY=10.0.0.2/32    # the proxy's address
```

Without `PULSEOPS_TRUSTED_PROXY`, every visitor appears to come from the proxy's address, so rate limits are shared by everyone and the audit log shows the proxy instead of the person. With it, the address comes from the proxy's `X-Forwarded-For`, and a client can't forge it because only the trusted proxy's header is believed.

> [!WARNING]
> Keep the web port closed to everything except the proxy (firewall or security group). Anyone who can reach port 8088 directly bypasses HTTPS.

## Strict Transport Security

The web container sends `Strict-Transport-Security` with a one-year lifetime. Browsers apply it only over HTTPS, so `http://localhost:8088` is unaffected. Once a domain has been served over HTTPS, browsers refuse plain HTTP for it for a year, so serve that domain only over HTTPS from then on.

## Checklist

- [ ] `https://your-domain` opens the sign-in page with a valid certificate.
- [ ] You stay signed in after a page reload.
- [ ] The **Connection** tab of a service shows `https://your-domain/otlp` as the endpoint.
- [ ] A verification or password-reset email links to `https://your-domain`.
- [ ] Port 8088 is not reachable from the internet.
