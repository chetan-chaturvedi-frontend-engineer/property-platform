# One server running the containers, a managed PostgreSQL database and a private S3 bucket.
# State is stored locally and contains the generated secrets: keep it private and backed up, never commit it.

terraform {
  required_version = ">= 1.6"
  required_providers {
    aws    = { source = "hashicorp/aws", version = "~> 6.0" }
    random = { source = "hashicorp/random", version = "~> 3.6" }
  }
}

provider "aws" {
  region = var.region
  default_tags {
    tags = { Project = "property-platform" }
  }
}

data "aws_caller_identity" "current" {}

data "aws_vpc" "default" {
  default = true
}

data "aws_subnets" "default" {
  filter {
    name   = "default-for-az"
    values = ["true"]
  }
}

data "aws_ssm_parameter" "ubuntu" {
  name = "/aws/service/canonical/ubuntu/server/24.04/stable/current/arm64/hvm/ebs-gp3/ami-id"
}

# ---------- network ----------

resource "aws_security_group" "server" {
  name        = "property-server"
  description = "Web traffic only; administration goes through SSM, so no SSH port"
  vpc_id      = data.aws_vpc.default.id

  ingress {
    from_port   = 80
    to_port     = 80
    protocol    = "tcp"
    cidr_blocks = ["0.0.0.0/0"]
  }
  ingress {
    from_port   = 443
    to_port     = 443
    protocol    = "tcp"
    cidr_blocks = ["0.0.0.0/0"]
  }
  egress {
    from_port   = 0
    to_port     = 0
    protocol    = "-1"
    cidr_blocks = ["0.0.0.0/0"]
  }
}

resource "aws_security_group" "database" {
  name        = "property-database"
  description = "PostgreSQL from the application server only"
  vpc_id      = data.aws_vpc.default.id

  ingress {
    from_port       = 5432
    to_port         = 5432
    protocol        = "tcp"
    security_groups = [aws_security_group.server.id]
  }
}

# ---------- database ----------

resource "random_password" "db" {
  length  = 32
  special = false
}

resource "aws_db_instance" "main" {
  identifier                 = "property-db"
  engine                     = "postgres"
  engine_version             = "17"
  instance_class             = var.db_instance_class
  allocated_storage          = 20
  max_allocated_storage      = 100
  storage_type               = "gp3"
  storage_encrypted          = true
  db_name                    = "property_app"
  username                   = "property_user"
  password                   = random_password.db.result
  vpc_security_group_ids     = [aws_security_group.database.id]
  publicly_accessible        = false
  multi_az                   = false
  backup_retention_period    = 7
  auto_minor_version_upgrade = true
  deletion_protection        = true
  skip_final_snapshot        = false
  final_snapshot_identifier  = "property-db-final"
  copy_tags_to_snapshot      = true
}

# ---------- uploaded files ----------

resource "aws_s3_bucket" "media" {
  bucket = "property-media-${data.aws_caller_identity.current.account_id}"
}

resource "aws_s3_bucket_public_access_block" "media" {
  bucket                  = aws_s3_bucket.media.id
  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

resource "aws_s3_bucket_versioning" "media" {
  bucket = aws_s3_bucket.media.id
  versioning_configuration {
    status = "Enabled"
  }
}

# Deleted files stay recoverable for 30 days.
resource "aws_s3_bucket_lifecycle_configuration" "media" {
  bucket     = aws_s3_bucket.media.id
  depends_on = [aws_s3_bucket_versioning.media]
  rule {
    id     = "expire-old-versions"
    status = "Enabled"
    filter {}
    noncurrent_version_expiration {
      noncurrent_days = 30
    }
  }
}

# ---------- image repositories ----------

resource "aws_ecr_repository" "app" {
  for_each             = toset(["property-api", "property-admin-web"])
  name                 = each.key
  image_tag_mutability = "IMMUTABLE"
  image_scanning_configuration {
    scan_on_push = true
  }
}

resource "aws_ecr_lifecycle_policy" "app" {
  for_each   = aws_ecr_repository.app
  repository = each.value.name
  policy = jsonencode({
    rules = [{
      rulePriority = 1
      description  = "Keep the last 5 images"
      selection    = { tagStatus = "any", countType = "imageCountMoreThan", countNumber = 5 }
      action       = { type = "expire" }
    }]
  })
}

# ---------- email (Amazon SES) ----------

locals {
  mail_from = "no-reply@${var.domain}"
}

resource "aws_sesv2_email_identity" "domain" {
  email_identity = var.domain
}

# SES SMTP needs its own access key. This user can do nothing but send from the one address.
resource "aws_iam_user" "mail" {
  name = "property-mail-sender"
}

resource "aws_iam_user_policy" "mail" {
  name = "send-otp-mail"
  user = aws_iam_user.mail.name
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Action    = "ses:SendRawEmail"
      Resource  = "*"
      Condition = { StringEquals = { "ses:FromAddress" = local.mail_from } }
    }]
  })
}

resource "aws_iam_access_key" "mail" {
  user = aws_iam_user.mail.name
}

# ---------- settings and secrets (read by the server at each deployment) ----------

resource "random_password" "app" {
  for_each = toset(["JWT_SECRET", "OTP_HMAC_SECRET"])
  length   = 64
  special  = false
}

locals {
  settings = {
    API_DOMAIN                     = "api.${var.domain}"
    ADMIN_DOMAIN                   = "admin.${var.domain}"
    DB_URL                         = "jdbc:postgresql://${aws_db_instance.main.address}:5432/property_app?sslmode=require"
    DB_HOST                        = aws_db_instance.main.address
    DB_USERNAME                    = aws_db_instance.main.username
    CORS_ALLOWED_ORIGINS           = "https://admin.${var.domain}"
    MEDIA_STORAGE                  = "s3"
    MEDIA_S3_BUCKET                = aws_s3_bucket.media.bucket
    MEDIA_S3_REGION                = var.region
    MANAGEMENT_HEALTH_MAIL_ENABLED = "false"
    OTP_EMAIL_PROVIDER             = "smtp"
    OTP_EMAIL_FROM                 = local.mail_from
    SMTP_HOST                      = "email-smtp.${var.region}.amazonaws.com"
    SMTP_PORT                      = "587"
    SMTP_USERNAME                  = aws_iam_access_key.mail.id
  }
}

resource "aws_ssm_parameter" "setting" {
  for_each = local.settings
  name     = "/property/app/${each.key}"
  type     = "String"
  value    = each.value
}

resource "aws_ssm_parameter" "secret" {
  for_each = toset(["DB_PASSWORD", "JWT_SECRET", "OTP_HMAC_SECRET", "SMTP_PASSWORD"])
  name     = "/property/app/${each.key}"
  type     = "SecureString"
  value = (each.key == "DB_PASSWORD" ? random_password.db.result
    : each.key == "SMTP_PASSWORD" ? aws_iam_access_key.mail.ses_smtp_password_v4
  : random_password.app[each.key].result)
}

# ---------- server ----------

resource "aws_iam_role" "server" {
  name = "property-server"
  assume_role_policy = jsonencode({
    Version   = "2012-10-17"
    Statement = [{ Effect = "Allow", Principal = { Service = "ec2.amazonaws.com" }, Action = "sts:AssumeRole" }]
  })
}

resource "aws_iam_role_policy_attachment" "server" {
  for_each = toset([
    "arn:aws:iam::aws:policy/AmazonSSMManagedInstanceCore",
    "arn:aws:iam::aws:policy/AmazonEC2ContainerRegistryReadOnly",
  ])
  role       = aws_iam_role.server.name
  policy_arn = each.key
}

resource "aws_iam_role_policy" "server" {
  name = "media-and-settings"
  role = aws_iam_role.server.id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Effect   = "Allow"
        Action   = ["s3:GetObject", "s3:PutObject", "s3:DeleteObject"]
        Resource = "${aws_s3_bucket.media.arn}/*"
      },
      {
        # Without this a missing file is reported as 403 instead of 404.
        Effect   = "Allow"
        Action   = "s3:ListBucket"
        Resource = aws_s3_bucket.media.arn
      },
      {
        Effect   = "Allow"
        Action   = "ssm:GetParametersByPath"
        Resource = "arn:aws:ssm:${var.region}:${data.aws_caller_identity.current.account_id}:parameter/property/app"
      },
    ]
  })
}

resource "aws_iam_instance_profile" "server" {
  name = "property-server"
  role = aws_iam_role.server.name
}

resource "aws_instance" "server" {
  ami                    = data.aws_ssm_parameter.ubuntu.value
  instance_type          = var.instance_type
  subnet_id              = sort(data.aws_subnets.default.ids)[0]
  vpc_security_group_ids = [aws_security_group.server.id]
  iam_instance_profile   = aws_iam_instance_profile.server.name
  user_data              = file("${path.module}/user-data.sh")

  metadata_options {
    http_tokens = "required"
    # 2 so that the API container can reach the instance role for S3.
    http_put_response_hop_limit = 2
  }

  root_block_device {
    volume_type = "gp3"
    volume_size = 30
    encrypted   = true
  }

  tags = { Name = "property-server" }

  lifecycle {
    # A newer Ubuntu image must not silently replace the running server.
    ignore_changes = [ami, user_data]
  }
}

resource "aws_eip" "server" {
  instance = aws_instance.server.id
  domain   = "vpc"
}

# ---------- cost alert ----------

resource "aws_budgets_budget" "monthly" {
  count        = var.budget_email == "" ? 0 : 1
  name         = "property-platform-monthly"
  budget_type  = "COST"
  limit_amount = tostring(var.budget_usd)
  limit_unit   = "USD"
  time_unit    = "MONTHLY"

  notification {
    comparison_operator        = "GREATER_THAN"
    threshold                  = 100
    threshold_type             = "PERCENTAGE"
    notification_type          = "ACTUAL"
    subscriber_email_addresses = [var.budget_email]
  }
}
