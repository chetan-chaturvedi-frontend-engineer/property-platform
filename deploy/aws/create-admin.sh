#!/bin/bash
# Create an admin user on the deployed server. You type the password; only its bcrypt hash leaves
# this computer. Needs "aws login" and the Terraform state from the deployment.
set -euo pipefail
export AWS_PAGER=""
HERE="$(cd "$(dirname "$0")" && pwd)"
out() { terraform -chdir="$HERE" output -raw "$1"; }

read -r -p "Admin email: " EMAIL
read -r -p "Full name: " NAME
read -r -s -p "Password: " PASS; echo
read -r -s -p "Repeat password: " AGAIN; echo

EMAIL="$(printf '%s' "$EMAIL" | tr '[:upper:]' '[:lower:]')"
[[ "$EMAIL" =~ ^[^[:space:]@]+@[^[:space:]@]+\.[^[:space:]@]+$ ]] || { echo "Not an email address"; exit 1; }
[ -n "$NAME" ] || { echo "Name is required"; exit 1; }
[ "$PASS" = "$AGAIN" ] || { echo "Passwords differ"; exit 1; }
# The same rules the app applies to passwords.
[[ ${#PASS} -ge 8 && "$PASS" =~ [A-Z] && "$PASS" =~ [a-z] && "$PASS" =~ [0-9] && "$PASS" =~ [^A-Za-z0-9] ]] ||
	{ echo "Use at least 8 characters with upper case, lower case, a digit and a symbol"; exit 1; }

HASH="$(printf '%s\n' "$PASS" | htpasswd -niBC 10 x | cut -d: -f2 | sed 's/^\$2y/$2a/')"
unset PASS AGAIN

b64() { printf '%s' "$1" | base64 | tr -d '\n'; }
SCRIPT="$(cat <<REMOTE
set -euo pipefail
cd /opt/property
set -a; . ./app.env; set +a
export PGPASSWORD="\$DB_PASSWORD" PGSSLMODE="\${PGSSLMODE:-require}"
docker run --rm -i -e PGPASSWORD -e PGSSLMODE postgres:17-alpine psql -q -h "\$DB_HOST" -U "\$DB_USERNAME" -d property_app \\
	-v ON_ERROR_STOP=1 \\
	-v email="\$(echo $(b64 "$EMAIL") | base64 -d)" \\
	-v name="\$(echo $(b64 "$NAME") | base64 -d)" \\
	-v hash="\$(echo $(b64 "$HASH") | base64 -d)" <<'SQL'
INSERT INTO users (email, password_hash, full_name, status, user_type, email_verified, notification_status, created_at)
VALUES (:'email', :'hash', :'name', 'active', 'admin', now(), false, now());
SQL
REMOTE
)"

REGION="$(out region)"
SERVER="$(out server_id)"
ID="$(aws ssm send-command --region "$REGION" --instance-ids "$SERVER" --document-name AWS-RunShellScript \
	--parameters "commands=[\"echo $(b64 "$SCRIPT") | base64 -d | bash\"]" --query Command.CommandId --output text)"
aws ssm wait command-executed --region "$REGION" --command-id "$ID" --instance-id "$SERVER" || true
STATUS="$(aws ssm get-command-invocation --region "$REGION" --command-id "$ID" --instance-id "$SERVER" --query Status --output text)"
if [ "$STATUS" = Success ]; then
	echo "Admin created: $EMAIL. Sign in on your admin dashboard."
else
	echo "Failed ($STATUS):"
	aws ssm get-command-invocation --region "$REGION" --command-id "$ID" --instance-id "$SERVER" --query StandardErrorContent --output text
	exit 1
fi
