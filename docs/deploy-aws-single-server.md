# Deploy to AWS: one server (about US$35 a month)

Applied and deployed to a real AWS account in December 2026.

```
api.example.com   ┐                        ┌─► API container ──► RDS PostgreSQL (private)
                  ├─► Caddy (HTTPS) on ────┤                └─► S3 (uploads, private)
admin.example.com ┘    one t4g.small       └─► dashboard container
```

The files are in [`deploy/aws/`](../deploy/aws). The price is a Mumbai list-price estimate without tax. For the larger
setup with a load balancer and Aurora, see [deploy-aws-console.md](deploy-aws-console.md).

## Before you start

- A domain you control.
- Sign in as an IAM user, not root: `aws logout`, then `aws login`.
- Colima running (`colima start`) and Terraform installed:

```bash
brew install hashicorp/tap/terraform
```

## 1. Settings

```bash
cp deploy/aws/terraform.tfvars.example deploy/aws/terraform.tfvars
```

Fill in `domain` and, for the cost alert, your email.

So that Terraform can use your `aws login` session, export temporary credentials in the shell where you run it:

```bash
eval "$(aws configure export-credentials --format env)"
```

## 2. Create the resources

```bash
terraform -chdir=deploy/aws init
```

Read the plan before confirming. Billing starts when it is applied. On the first apply the server may not appear in Systems
Manager for a while, because its agent starts before the new IAM role takes effect; rebooting the instance fixes it.

```bash
terraform -chdir=deploy/aws apply
```

`terraform.tfstate` holds the database password and app secrets. It is git-ignored; keep it private and back it up.

## 3. DNS

Add every record from this output at your DNS provider (Hostinger: **Domains → DNS**). It lists the `api` and `admin`
**A records** and three **CNAME records** that let Amazon SES sign your mail. Enter only the name shown, without the
domain. Keep existing records.

```bash
terraform -chdir=deploy/aws output dns_records
```

HTTPS certificates are issued only after the A records resolve. Check that the domain has one `_dmarc` TXT record; if
it has none, add `v=DMARC1; p=none;`.

## 4. Email (Amazon SES)

Terraform creates the sending domain, a user that can only send from `no-reply@<domain>`, and stores its SMTP
password for the server. There is nothing to copy.

A new SES account is in the **sandbox**: it sends only to addresses you have verified, so real users get no OTP.
Once the domain shows **Verified**, go to **Amazon SES (Mumbai) → Account dashboard → Request production access**
(mail type *Transactional*; describe the OTP codes). AWS usually replies within a day or so. To test before then, add
your own address under **Identities → Create identity → Email address**.

Optional settings such as the Razorpay keys go in **Systems Manager → Parameter Store** under `/property/app/`
(type **SecureString**; no single quotes).

## 5. Deploy

```bash
deploy/aws/deploy.sh
```

This builds both images on your Mac, pushes them and restarts the server on them. Run it again for every new version
and after changing a parameter. The API is unavailable for a short time while it restarts.

## 6. First admin user

There is no default login. Create yours; the script asks for email, name and password:

```bash
deploy/aws/create-admin.sh
```

Sign in at `https://admin.example.com`, and point mobile release builds at `https://api.example.com/api/v1`.

## Looking after it

- **Logs** (in a Session Manager shell): `cd /opt/property && sudo docker compose -f compose.server.yaml logs -f api`
- **Server updates:** `sudo apt update && sudo apt upgrade`, then reboot when asked. The containers start again.
- **Database backups** are kept for 7 days. Deleted uploads are recoverable for 30 days.
- **Push notifications stay off**: the app reads the Firebase key from a file, which this setup does not provide.

## Removing everything

The database has deletion protection and the media bucket must be empty. Turn protection off, empty the bucket, then run
`terraform -chdir=deploy/aws destroy`. A final database snapshot (`property-db-final`) is kept and billed until you
delete it.
