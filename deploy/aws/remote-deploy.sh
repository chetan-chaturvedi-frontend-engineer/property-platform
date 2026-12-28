#!/bin/bash
# Runs on the server, sent by deploy.sh. Needs REGION, API_IMAGE and ADMIN_IMAGE.
set -euo pipefail
# Remote commands may start without these; the AWS CLI is a snap.
export HOME="${HOME:-/root}" PATH="$PATH:/snap/bin"
cd /opt/property
umask 077
cloud-init status --wait >/dev/null

# Settings and secrets from Parameter Store. Single quotes keep Compose from expanding "$".
aws ssm get-parameters-by-path --region "$REGION" --path /property/app --with-decryption --output json |
	python3 -c '
import json, sys
for p in json.load(sys.stdin)["Parameters"]:
    name, value = p["Name"].rsplit("/", 1)[1], p["Value"]
    if "\x27" in value or "\n" in value:
        sys.exit(name + " must not contain a single quote or a line break")
    print(name + "=\x27" + value + "\x27")
' >app.env

{
	grep -E '^(API_DOMAIN|ADMIN_DOMAIN)=' app.env
	echo "API_IMAGE=$API_IMAGE"
	echo "ADMIN_IMAGE=$ADMIN_IMAGE"
} >.env

# Database shell: sudo /opt/property/psql.sh
cat >psql.sh <<'PSQL'
#!/bin/bash
set -euo pipefail
cd /opt/property
set -a; . ./app.env; set +a
PGPASSWORD="$DB_PASSWORD" exec docker run --rm -it -e PGPASSWORD -e PGSSLMODE=require postgres:17-alpine \
	psql -h "$DB_HOST" -U "$DB_USERNAME" -d property_app
PSQL
chmod 700 psql.sh

aws ecr get-login-password --region "$REGION" |
	docker login --username AWS --password-stdin "${API_IMAGE%%/*}"
docker compose -f compose.server.yaml pull --quiet
docker compose -f compose.server.yaml up -d --remove-orphans --wait --wait-timeout 300
docker image prune -af >/dev/null
docker compose -f compose.server.yaml ps
