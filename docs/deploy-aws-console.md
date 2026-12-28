# Deploy to AWS with the Console

Not yet run against a real AWS account. Console labels change often; if one differs, look for the nearest match.

```
mobile app ─────────────► api.example.com ──► Load balancer ──► API container (ECS Fargate)
                                                                  │            │
browser ──► admin.example.com ──► CloudFront ──► S3 (dashboard)   ▼            ▼
                                                          Aurora PostgreSQL   S3 (media)
```

The dashboard is served from S3, so the `admin-web` container is only used locally.

## Before you start

- **A domain you control** (any registrar). Replace `example.com` everywhere. The dashboard and API must be
  subdomains of the same domain, or the login cookies will not work.
- **Region:** `ap-south-1` (Mumbai) for everything, except the CloudFront certificate in step 10.
- **Cost:** roughly **US$90-130 a month** while it runs, mostly Aurora, the load balancer, Fargate and public IPv4
  addresses. This is an estimate; check the [AWS Pricing Calculator](https://calculator.aws).
- First create a budget alert: **Billing and Cost Management → Budgets → Create budget**.
- Install the AWS CLI on your Mac and sign in (needed to upload the image and dashboard):

```bash
brew install awscli
```

```bash
aws login
```

Note your 12-digit **account ID** (top right of the Console). It appears below as `<account-id>`.

## 1. Security groups

**VPC → Security groups → Create**, all in the **default VPC**. Create them in this order:

| Name | Inbound rules |
|---|---|
| `property-alb-sg` | HTTP 80 and HTTPS 443 from `0.0.0.0/0` |
| `property-api-sg` | Custom TCP 8080 from `property-alb-sg` |
| `property-db-sg` | PostgreSQL 5432 from `property-api-sg` |

Leave outbound rules as they are.

## 2. Aurora PostgreSQL

**RDS → Create database → Standard (full) create**

- Engine **Aurora (PostgreSQL compatible)**, version 17.x
- Template **Production**, or **Dev/Test** to save money
- Cluster identifier `property-db`
- Master username `property_user`
- Credentials **Self managed**. Set a long password of letters and digits and keep it for step 4. (The AWS-managed
  option rotates the password, and the running container would not pick up the new one.)
- Capacity **Serverless v2**, minimum 0.5 ACU, maximum 2 ACU
- No Aurora Replica (add one later for failover)
- VPC default, **Public access: No**, security group `property-db-sg` only
- Enable **RDS Data API** (used in step 11)
- Additional configuration: **Initial database name `property_app`**, backups 7 days, deletion protection on

When it is available, copy the **writer endpoint**.

## 3. Media bucket

**S3 → Create bucket**: name `property-media-<account-id>`, region Mumbai, **Block all public access on**,
default encryption on. Turn on **Versioning** if you want to recover deleted files.

## 4. Secrets

**Secrets Manager → Store a new secret → Other type of secret**.

| Secret name | Keys and values |
|---|---|
| `property/db` | `username` = `property_user`, `password` = the password from step 2 |
| `property/app` | `JWT_SECRET`, `OTP_HMAC_SECRET`, `SMTP_USERNAME`, `SMTP_PASSWORD` |

Generate the two app secrets separately, running this once for each:

```bash
openssl rand -base64 48
```

SMTP: use your mail provider, or Amazon SES (**SES → SMTP settings**). A new SES account is in the sandbox and sends
only to verified addresses until you request production access.

Copy both **secret ARNs**.

## 5. Push the API image

**ECR → Create repository** named `property-api`. Then, from the repo root on your Mac:

```bash
aws ecr get-login-password --region ap-south-1 | docker login --username AWS --password-stdin <account-id>.dkr.ecr.ap-south-1.amazonaws.com
```

```bash
docker build --platform linux/arm64 -t <account-id>.dkr.ecr.ap-south-1.amazonaws.com/property-api:v1 ./backend
```

```bash
docker push <account-id>.dkr.ecr.ap-south-1.amazonaws.com/property-api:v1
```

## 6. IAM roles

**IAM → Roles → Create role → AWS service → Elastic Container Service → Elastic Container Service Task**.

**Role `property-api-execution`** (lets ECS start the container): attach `AmazonECSTaskExecutionRolePolicy`, then add
this inline policy with your two secret ARNs:

```json
{
  "Version": "2012-10-17",
  "Statement": [
    { "Effect": "Allow", "Action": "secretsmanager:GetSecretValue",
      "Resource": ["<db-secret-arn>", "<app-secret-arn>"] }
  ]
}
```

**Role `property-api-task`** (what the app itself may do): inline policy only.

```json
{
  "Version": "2012-10-17",
  "Statement": [
    { "Effect": "Allow", "Action": ["s3:GetObject", "s3:PutObject", "s3:DeleteObject"],
      "Resource": "arn:aws:s3:::property-media-<account-id>/*" },
    { "Effect": "Allow", "Action": "s3:ListBucket",
      "Resource": "arn:aws:s3:::property-media-<account-id>" }
  ]
}
```

## 7. Task definition

**ECS → Task definitions → Create**

- Family `property-api`, launch type **Fargate**, **Linux/ARM64**
- CPU 0.5 vCPU, memory **2 GB**
- Task role `property-api-task`, execution role `property-api-execution`
- Container `api`, image `<account-id>.dkr.ecr.ap-south-1.amazonaws.com/property-api:v1`, port **8080**
- Logging: keep **CloudWatch** on

Environment variables of type **Value**:

| Name | Value |
|---|---|
| `DB_URL` | `jdbc:postgresql://<writer-endpoint>:5432/property_app?sslmode=require` |
| `CORS_ALLOWED_ORIGINS` | `https://admin.example.com` |
| `MEDIA_STORAGE` | `s3` |
| `MEDIA_S3_BUCKET` | `property-media-<account-id>` |
| `MEDIA_S3_REGION` | `ap-south-1` |
| `MANAGEMENT_HEALTH_MAIL_ENABLED` | `false` |
| `OTP_EMAIL_PROVIDER` | `smtp` |
| `OTP_EMAIL_FROM` | `no-reply@example.com` |
| `SMTP_HOST` | your SMTP host |
| `SMTP_PORT` | `587` |

Environment variables of type **ValueFrom** (the trailing `::` is required):

| Name | ValueFrom |
|---|---|
| `DB_USERNAME` | `<db-secret-arn>:username::` |
| `DB_PASSWORD` | `<db-secret-arn>:password::` |
| `JWT_SECRET` | `<app-secret-arn>:JWT_SECRET::` |
| `OTP_HMAC_SECRET` | `<app-secret-arn>:OTP_HMAC_SECRET::` |
| `SMTP_USERNAME` | `<app-secret-arn>:SMTP_USERNAME::` |
| `SMTP_PASSWORD` | `<app-secret-arn>:SMTP_PASSWORD::` |

**Do not set `SPRING_PROFILES_ACTIVE`** or any `AWS_ACCESS_KEY_ID`. Add `RAZORPAY_KEY_ID`, `RAZORPAY_KEY_SECRET` and
`RAZORPAY_WEBHOOK_SECRET` the same way as the other secrets when you take payments.

## 8. Certificate and load balancer

**Certificate:** in Mumbai, **Certificate Manager → Request** a public certificate for `api.example.com`, DNS
validation. Add the shown CNAME record at your DNS provider and wait for **Issued**.

**Target group:** **EC2 → Target groups → Create**: type **IP addresses**, name `property-api-tg`, HTTP **8080**,
default VPC, health check path `/actuator/health`. Register no targets; ECS does that.

**Load balancer:** **EC2 → Load balancers → Create → Application Load Balancer**: name `property-alb`,
internet-facing, default VPC, at least two subnets, security group `property-alb-sg`.

- Listener **HTTPS 443** → forward to `property-api-tg`, with the certificate above
- Listener **HTTP 80** → redirect to HTTPS 443

**DNS:** add a CNAME record `api` → the load balancer's DNS name.

## 9. Run the API

**ECS → Clusters → Create** `property` (Fargate). In it, **Services → Create**:

- Task definition `property-api`, service name `property-api`, **desired tasks 1**
- Networking: default VPC, public subnets, security group `property-api-sg`, **Public IP: on** (needed to reach ECR,
  S3 and your mail server without a paid NAT gateway; the security group still blocks direct access)
- Load balancing: existing `property-alb`, its 443 listener and `property-api-tg`
- Health check grace period **120** seconds

Keep one task: rate limits and chat connections are held in memory. During a deployment two tasks run briefly.

Wait until the target group shows **healthy**, then:

```bash
curl https://api.example.com/actuator/health
```

If the task keeps stopping, read its **Logs** tab and the stopped reason.

## 10. Dashboard

1. **S3 → Create bucket** `property-admin-<account-id>`, **Block all public access on**.
2. Build and upload from the repo root:

```bash
cd admin-web && npm ci && VITE_API_BASE_URL=https://api.example.com/api/v1 VITE_APP_ENV=production npm run build
```

```bash
aws s3 sync admin-web/dist s3://property-admin-<account-id> --delete
```

3. Switch the Console region to **N. Virginia (us-east-1)** and request a certificate for `admin.example.com`.
   CloudFront only accepts certificates from that region.
4. **CloudFront → Create distribution**:
   - Origin: the dashboard bucket, with **Origin access control**; apply the bucket policy CloudFront offers
   - Viewer protocol **Redirect HTTP to HTTPS**
   - Response headers policy **SecurityHeadersPolicy**
   - Alternate domain name `admin.example.com` with the certificate
   - Default root object `index.html`
5. **Error pages → Create custom error response**: for **403** and again for **404**, return `/index.html` with
   status **200**.
6. **DNS:** add a CNAME record `admin` → the distribution's `*.cloudfront.net` name.

## 11. First admin user

The database starts empty and has no public access. Create a password hash on your Mac, then change `$2y` at the start
to `$2a`:

```bash
htpasswd -nBC 10 x | cut -d: -f2
```

**RDS → Query Editor**: choose `property-db`, connect with the `property/db` secret ARN and database `property_app`:

```sql
INSERT INTO users (email, password_hash, full_name, status, user_type, email_verified, notification_status, created_at)
VALUES ('you@example.com', '<hash>', 'Your Name', 'active', 'admin', now(), false, now());
```

Use a lowercase email. Sign in at `https://admin.example.com`.

## 12. Mobile app

Point release builds at `https://api.example.com/api/v1`; chat uses `wss://api.example.com/api/v1/ws/chat`.

## Deploying a new version

**API:** build and push with a new tag (`v2`), create a new task definition revision with that image, then
**Services → property-api → Update** to the new revision. Database migrations run when the container starts.

**Dashboard:** rebuild and sync as in step 10, then **CloudFront → Invalidations → Create** with path `/*`.

## Known gaps

- **Push notifications stay off.** The app reads the Firebase key from a file, and this setup provides none. It needs a
  small code change to read the key from a secret.
- **SMS OTP is not available**; there is no SMS provider yet.
- One API task and one database instance means no automatic failover to a standby.

## Removing everything

Delete in this order: ECS service and cluster, load balancer, target group, CloudFront distribution (disable first),
Aurora (turn off deletion protection; take a final snapshot if you need the data), both S3 buckets (empty first),
ECR repository, secrets, certificates, security groups, CloudWatch log group, and the DNS records.

Once the new setup works, stop or terminate the old EC2 instance and release its Elastic IP.
