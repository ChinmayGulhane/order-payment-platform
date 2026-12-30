# Order and payment platform

A portfolio project using synthetic data and test-mode payments only. See [DESIGN.md](DESIGN.md).

## Requirements

Docker with Compose, and JDK 25. Maven comes from the wrapper.

## Run

```powershell
powershell -ExecutionPolicy Bypass -File scripts/new-env.ps1
sh scripts/new-cert.sh   # needs Git Bash
docker compose up --build --wait
```

| Address | What |
|---|---|
| https://localhost:8443 | The shop. The browser warns about the self-signed certificate |
| http://localhost:8025 | Captured emails, such as the sign-up confirmation |
| http://localhost:8180/auth/admin | Keycloak console. User `keycloak-admin`, password in `.env` |

To make an administrator, sign up in the shop, then give that user the `admin` role in the Keycloak console. Open
"All orders" and choose "Verify it's you" to set up the one-time code. Do this at once: until a code is set up, anyone
with the password could register their own.

## Test

Run these from `services/`:

```powershell
.\mvnw.cmd test      # no Docker needed
.\mvnw.cmd verify    # adds the Testcontainers tests
```

## Status

| Phase | State |
|---|---|
| 0: skeleton | Built and tested in CI |
| 1: orders | Built and tested in CI |
| 2: inventory and Kafka | Built and tested in CI |
| 3: login, gateway and UI shell | Tested in CI with a stand-in login server. Keycloak and Nginx start in CI, but signing up, logging in and one-time codes with real Keycloak are **not tested yet** |
| 4: payments and checkout | Tested locally on JDK 21 with the fake payment provider, **not in CI yet**. The Stripe adapter is tested only against a local stand-in, and the website cannot take a Stripe card yet |

## Smoke test

`sh scripts/smoke.sh` checks a running stack from the outside.
