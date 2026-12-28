# Run the platform in containers

| Service | What it is | Local address | Later on AWS |
|---|---|---|---|
| `db` | PostgreSQL 17 | `localhost:5433` | Aurora PostgreSQL |
| `api` | Spring Boot (`backend/Dockerfile`) | http://localhost:8080/api/v1 | one container task |
| `admin-web` | nginx + built dashboard (`admin-web/Dockerfile`) | http://localhost:8088 | S3 + CloudFront, or this container |
| `s3` | S3 stand-in (Adobe S3Mock) for uploaded files | not published | private S3 bucket |

The mobile app is not containerised; point it at the `api` address.

## Commands

Needs Docker with Compose 2.24 or newer. Run from the repo root.

On a Mac with Colima (instead of Docker Desktop), start it first; `colima stop` shuts it down:

```bash
colima start --cpu 4 --memory 6
```

```bash
docker compose up --build -d
```

```bash
docker compose logs -f api
```

```bash
docker compose down
```

`down` keeps the data. `docker compose down -v` also **deletes** the database and uploads.

This setup runs the `dev` profile: OTP codes are printed in the API log, cookies work over plain HTTP and paid plans
activate without payment. Ports are bound to this computer only. **Never deploy this compose file to a server.**

The database starts empty and separate from your Postgres.app one. Flyway creates the schema on first start.

If a start fails with "port is already allocated", stop whatever uses it: a backend started with `./mvnw` also
uses 8080.

## First admin user

Create a password hash (it prompts for the password), then replace `$2y` at the start of the hash with `$2a`:

```bash
htpasswd -nBC 10 x | cut -d: -f2
```

Open a database shell:

```bash
docker compose exec db psql -U property_user -d property_app
```

Insert the user with your email and hash:

```sql
INSERT INTO users (email, password_hash, full_name, status, user_type, email_verified, notification_status, created_at)
VALUES ('you@example.com', '<hash>', 'Your Name', 'active', 'admin', now(), false, now());
```

Use the `admin` role: `super-admin` is not granted several modules (banners, blogs, FAQs, pages, leads and others).

## Before the AWS deployment

Not done yet:

1. **Create the AWS services**: follow [deploy-aws-single-server.md](deploy-aws-single-server.md) (cheaper) or
   [deploy-aws-console.md](deploy-aws-console.md).
2. **One API copy only.** Rate limits and chat sockets are held in memory. More copies need Redis.

### S3 bucket

- Keep **Block Public Access** on. Files are only served through the API's authorized endpoints.
- Give the API's task role `s3:GetObject`, `s3:PutObject` and `s3:DeleteObject` on `arn:aws:s3:::<bucket>/*`, and
  `s3:ListBucket` on `arn:aws:s3:::<bucket>`. Without `ListBucket`, S3 answers 403 instead of 404 for a missing file
  and the API returns an error instead of "not found".
- Set `MEDIA_STORAGE=s3`, `MEDIA_S3_BUCKET` and `MEDIA_S3_REGION`. Leave `MEDIA_S3_ENDPOINT`, `MEDIA_S3_PATH_STYLE` and
  the `AWS_*` keys unset; the SDK uses the task role.
- Seeking within a video reads from the start of the object up to the requested position. If video traffic grows,
  add ranged S3 reads or serve public media through CloudFront.
- Files already in a local `MEDIA_STORAGE_ROOT` are not copied automatically.

Settings that differ from local:

- Leave `SPRING_PROFILES_ACTIVE` unset. Provide `JWT_SECRET`, `OTP_HMAC_SECRET` and the database password from
  AWS Secrets Manager, and configure SMTP (see `backend/.env.example`).
- `DB_URL=jdbc:postgresql://<aurora-writer-endpoint>:5432/property_app?sslmode=require`
- Keep `AUTH_COOKIE_SECURE` at its default (`true`) and set `CORS_ALLOWED_ORIGINS` to the dashboard's HTTPS origin.
- `admin-web/nginx/default.conf` is written for Docker's network (resolver `127.0.0.11`, host `api`). On AWS, either
  route `/api/*` to the API at the load balancer or CloudFront, or change that block. `X-Forwarded-Proto` there must
  then reflect the original HTTPS request.
- Check that client IPs still reach the API correctly through the load balancer; rate limits depend on them.
